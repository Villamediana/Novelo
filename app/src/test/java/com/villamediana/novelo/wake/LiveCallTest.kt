package com.villamediana.novelo.wake

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The voice command's conversation, rule by rule, against a made-up server (the real protocol is tested on the
 * server's side, test/live.test.js): the "Oi" only when she paused, what she said handed to the Mind, the result
 * said, and the hang-up when it is quiet — each second of GPT-Live is billed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveCallTest {
    private class FakeLink : LiveLink {
        val texts = ArrayList<JsonObject>()
        val audio = ArrayList<ByteArray>()
        var closed = false
        override fun send(text: String): Boolean { texts += Json.parseToJsonElement(text).jsonObject; return true }
        override fun send(bytes: ByteArray): Boolean { audio += bytes; return true }
        override fun close() { closed = true }
        fun of(type: String) = texts.filter { it["type"]?.jsonPrimitive?.content == type }
    }

    private class FakeSound(override val headset: Boolean = false, override val echoCancelled: Boolean = false) : CallSound {
        val played = ArrayList<ShortArray>()
        var stopped = false
        override fun play(pcm: ShortArray) { played += pcm }
        override fun drained() = true
        override fun stop() { stopped = true }
    }

    private class Call(scope: TestScope, val headset: Boolean = false, oi: ShortArray? = null, echoCancelled: Boolean = false, val mind: suspend (String) -> String = { "Anotei: $it." }) {
        val link = FakeLink()
        lateinit var events: LiveEvents
        val sound = FakeSound(headset, echoCancelled)
        var end: LiveCall.End? = null
        var confirmed = 0
        val asked = ArrayList<String>()
        val call = LiveCall(
            scope = scope.backgroundScope,
            dialer = { e -> events = e; link },
            words = LiveWords("Você é a voz do Novelo.", "Diga agora apenas \"Oi\".", "Não consegui ouvir.", "Ainda estou organizando.", greetAudio = oi),
            sound = sound,
            ask = { said -> asked += said; mind(said) },
            clock = { scope.testScheduler.currentTime },
            ended = { end = it },
            confirmed = { confirmed++ },
        )
    }

    private val quiet = ShortArray(1280)
    private val voice = ShortArray(1280) { i -> if (i % 2 == 0) 3000 else -3000 }
    private fun loud(n: Int = 1600) = ByteArray(n * 2) { i -> if (i % 4 < 2) 0x40 else 0xC0.toByte() }
    private fun TestScope.feed(c: Call, chunk: ShortArray, n: Int) = repeat(n) { c.call.mic(chunk); advanceTimeBy(80); runCurrent() }
    private fun TestScope.ready(c: Call) {
        c.events.opened(); runCurrent()
        c.events.text("""{"type":"novelo.ready","session":"live_1","max_s":150}"""); runCurrent()
    }

    @Test fun calledAndPausedItSaysOiHandsTheRequestToTheMindSaysTheResultAndHangsUp() = runTest {
        val c = Call(this)
        c.call.start(List(12) { voice })
        runCurrent()
        assertTrue(c.call.active)
        // The conversation opens with the app's words and voice.
        c.events.opened(); runCurrent()
        val start = c.link.of("start").single()
        assertEquals("Você é a voz do Novelo.", start["instructions"]!!.jsonPrimitive.content)
        assertEquals("16000", start["rate"]!!.jsonPrimitive.content)
        // She paused after "Novelo": it says "Oi"; what the microphone heard while it opened goes at once.
        feed(c, quiet, 5)
        c.events.text("""{"type":"novelo.ready","session":"live_1","max_s":150}"""); runCurrent()
        assertEquals(1, c.link.of("session.instructions.append").size)
        assertEquals(12 + 5, c.link.audio.size)
        // Its "Oi" is played.
        c.events.binary(loud()); runCurrent()
        assertEquals(1, c.sound.played.size)
        feed(c, quiet, 8)
        // She asks; GPT-Live hears it and hands it over when she is done.
        feed(c, voice, 20)
        c.events.text("""{"type":"session.input_transcript.delta","delta":"Novelo,","start_ms":2000,"end_ms":2200}""")
        c.events.text("""{"type":"session.input_transcript.delta","delta":" lembra de comprar leite","start_ms":2200,"end_ms":3400}""")
        c.events.text("""{"type":"session.delegation.created","offset_ms":3500,"delegation":{"id":"item_1","type":"delegation","target":"client"}}""")
        runCurrent()
        feed(c, quiet, 10)
        assertEquals(listOf("lembra de comprar leite"), c.asked)
        val result = c.link.of("session.commentary.append").single()
        assertEquals("item_1", result["delegation_id"]!!.jsonPrimitive.content)
        assertEquals("Anotei: lembra de comprar leite.", result["content"]!!.jsonPrimitive.content)
        // It says the result…
        repeat(10) { c.events.binary(loud()); c.call.mic(quiet); advanceTimeBy(80); runCurrent() }
        assertTrue(c.link.of("session.close").isEmpty())
        // …and a short silence later it hangs up by itself.
        feed(c, quiet, 40)
        assertEquals(1, c.link.of("session.close").size)
        c.events.text("""{"type":"session.closed","reason":"close_requested","usage":{"seconds":11.0}}"""); runCurrent()
        advanceTimeBy(100); runCurrent()
        assertNull(c.end!!.code)
        assertEquals(1, c.end!!.asked)
        assertTrue(c.sound.stopped)
        assertFalse(c.call.active)
    }

    @Test fun aCommandInOneBreathHasNoOi() = runTest {
        val c = Call(this)
        c.call.start(List(12) { voice })
        runCurrent()
        c.events.opened(); runCurrent()
        // She goes on talking right after "Novelo", while it opens.
        feed(c, voice, 10)
        c.events.text("""{"type":"novelo.ready"}"""); runCurrent()
        assertTrue(c.link.of("session.instructions.append").isEmpty())
        assertEquals(22, c.link.audio.size)
    }

    @Test fun itsOiIsPlayedOnThePhoneAtOnceWhileTheSessionOpensAndNotAskedOfGptLive() = runTest {
        val oi = ShortArray(5_440) { i -> if (i % 2 == 0) 4000 else -4000 } // 0.34 s
        val c = Call(this, oi = oi)
        c.call.start(List(12) { voice })
        runCurrent()
        c.events.opened(); runCurrent()
        // A quarter of a second of quiet after "Novelo": the "Oi" plays, before the server is even ready.
        feed(c, quiet, 2)
        assertTrue(c.sound.played.isEmpty())
        feed(c, quiet, 1)
        assertEquals(1, c.sound.played.size)
        // While it plays, what the microphone hears (its own voice) goes as silence.
        feed(c, voice, 3)
        c.events.text("""{"type":"novelo.ready"}"""); runCurrent()
        assertTrue(c.link.of("session.instructions.append").isEmpty())
        val sentWhileOi = c.link.audio.drop(12 + 3)
        assertTrue(sentWhileOi.isNotEmpty() && sentWhileOi.all { b -> b.all { it == 0.toByte() } })
        c.call.hangUp(); runCurrent()
    }

    @Test fun whenItIsAlreadyKnownWhetherSheWentOnTalkingItsOiComesAtOnceOrNot() = runTest {
        for (spoke in listOf(false, true)) {
            val c = Call(this, oi = ShortArray(5_440) { 1000 })
            c.call.start(List(20) { voice }, spoke = spoke)
            runCurrent()
            assertEquals(1, c.confirmed)
            assertEquals(if (spoke) 0 else 1, c.sound.played.size)
            c.call.hangUp(); runCurrent()
        }
    }

    @Test fun inOneBreathItsOiIsNotPlayedEither() = runTest {
        val c = Call(this, oi = ShortArray(5_440) { 1000 })
        c.call.start(List(12) { voice })
        runCurrent()
        feed(c, voice, 6)
        assertTrue(c.sound.played.isEmpty())
        c.call.hangUp(); runCurrent()
    }

    @Test fun oiAndNothingMoreHangsUpAfterAFewSeconds() = runTest {
        val c = Call(this)
        c.call.start(emptyList())
        runCurrent()
        ready(c)
        feed(c, quiet, 60) // 4.8 s
        assertTrue(c.link.of("session.close").isEmpty())
        feed(c, quiet, 20) // 6.4 s
        assertEquals(1, c.link.of("session.close").size)
        assertEquals(0, c.asked.size)
    }

    @Test fun sheCanTalkOverItOutLoudWithTheEchoCancellerAndWithEarphones() = runTest {
        // GPT-Live is full duplex: it stops by itself when she interrupts, as long as it hears her. While it talks,
        // her voice goes in — out loud with the phone's echo canceller (the call's mode), and with earphones; only a
        // phone without the canceller sends silence then (its own voice would come back to it).
        for ((headset, cancelled) in listOf(false to true, true to false, false to false)) {
            val c = Call(this, headset = headset, echoCancelled = cancelled)
            c.call.start(emptyList())
            runCurrent()
            ready(c)
            val before = c.link.audio.size
            // It speaks while she talks.
            c.events.binary(loud()); runCurrent()
            c.call.mic(voice); runCurrent()
            val sent = c.link.audio.drop(before).last()
            assertEquals("headset=$headset cancelled=$cancelled", headset || cancelled, sent.any { it != 0.toByte() })
            c.call.hangUp(); runCurrent()
        }
    }

    @Test fun withTheEchoCancellerItsOiFromThePhoneStillGoesAsSilenceWhileItOpens() = runTest {
        // The canceller may not be on yet in the first moment (the microphone switches when the call begins).
        val c = Call(this, oi = ShortArray(5_440) { i -> if (i % 2 == 0) 4000 else -4000 }, echoCancelled = true)
        c.call.start(List(12) { voice })
        runCurrent()
        c.events.opened(); runCurrent()
        feed(c, quiet, 3)
        assertEquals(1, c.sound.played.size)
        feed(c, voice, 3)
        c.events.text("""{"type":"novelo.ready"}"""); runCurrent()
        val sentWhileOi = c.link.audio.drop(12 + 3)
        assertTrue(sentWhileOi.isNotEmpty() && sentWhileOi.all { b -> b.all { it == 0.toByte() } })
        c.call.hangUp(); runCurrent()
    }

    @Test fun theServerSaysNoAndItEndsWithItsReason() = runTest {
        val c = Call(this)
        c.call.start(emptyList())
        runCurrent()
        c.events.closed("quota", "O limite de hoje deste aparelho acabou."); runCurrent()
        advanceTimeBy(100); runCurrent()
        assertEquals("quota", c.end!!.code)
        assertFalse(c.call.active)
    }

    @Test fun aServerThatNeverAnswersIsGivenUp() = runTest {
        val c = Call(this)
        c.call.start(emptyList())
        runCurrent()
        advanceTimeBy(LiveCall.READY_MS + 500); runCurrent()
        advanceTimeBy(100); runCurrent()
        assertEquals("busy", c.end!!.code)
    }

    @Test fun aMindThatTakesTooLongIsSaidToBeStillGoing() = runTest {
        val never = CompletableDeferred<String>()
        val c = Call(this, mind = { never.await() })
        c.call.start(emptyList())
        runCurrent()
        ready(c)
        c.events.text("""{"type":"session.input_transcript.delta","delta":" o que eu tenho hoje","start_ms":500,"end_ms":1500}""")
        c.events.text("""{"type":"session.delegation.created","offset_ms":1600,"delegation":{"id":"item_9"}}""")
        runCurrent()
        // While the Mind works, nothing hangs up.
        repeat(15) { feed(c, quiet, 25) }
        assertTrue(c.link.of("session.close").isEmpty())
        assertTrue(c.link.of("session.commentary.append").isEmpty())
        advanceTimeBy(LiveCall.WORK_MAX_MS); runCurrent()
        assertEquals("Ainda estou organizando.", c.link.of("session.commentary.append").single()["content"]!!.jsonPrimitive.content)
    }

    @Test fun nothingHeardIsSaidSoAndTheMindIsNotAsked() = runTest {
        val c = Call(this)
        c.call.start(emptyList())
        runCurrent()
        ready(c)
        c.events.text("""{"type":"session.delegation.created","offset_ms":900,"delegation":{"id":"item_2"}}"""); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals("Não consegui ouvir.", c.link.of("session.commentary.append").single()["content"]!!.jsonPrimitive.content)
        assertTrue(c.asked.isEmpty())
    }

    @Test fun twoRequestsInOneCallEachGetsItsOwnWords() = runTest {
        val c = Call(this)
        c.call.start(emptyList())
        runCurrent()
        ready(c)
        c.events.text("""{"type":"session.input_transcript.delta","delta":" lembra de comprar leite","start_ms":500,"end_ms":1500}""")
        c.events.text("""{"type":"session.delegation.created","offset_ms":1600,"delegation":{"id":"a"}}"""); runCurrent()
        advanceTimeBy(1000); runCurrent()
        c.events.text("""{"type":"session.input_transcript.delta","delta":" e pão também","start_ms":4000,"end_ms":4800}""")
        c.events.text("""{"type":"session.delegation.created","offset_ms":4900,"delegation":{"id":"b"}}"""); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals(listOf("lembra de comprar leite", "e pão também"), c.asked)
    }

    @Test fun theWordThatCallsItIsLeftOutOfWhatSheAsked() {
        assertEquals("lembra de comprar leite", LiveCall.clean("Novelo, lembra de comprar leite"))
        assertEquals("o que eu tenho hoje?", LiveCall.clean(" Oi Novelo! o que eu tenho hoje?"))
        assertEquals("recuérdame comprar pan", LiveCall.clean("Novela, recuérdame comprar pan"))
        assertEquals("comprar novelo de lã", LiveCall.clean("comprar novelo de lã"))
        assertEquals("Lembra de comprar leite.", Speak.of("Lembra de comprar leite"))
        assertEquals("Hoje: Pagar a luz. Ligar pro João.", Speak.of("Hoje:\n- Pagar a luz\n- **Ligar** pro João"))
    }
}
