package com.villamediana.novelo.wake

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The second ear: what the transcription writes decides (measured in tools/wake: natural voices, look-alikes). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WakeCheckTest {
    @Test fun theWordAsTranscriptionsWriteItButNeverNovela() {
        // What gpt-4o-mini-transcribe wrote for held-out voices saying "Novelo".
        for (t in listOf("Novelo.", "Novelo!", "Ei, Novelo.", "No velo.", "no ve lo", "Nobelo", "novelu", "Novel?", "Novello", "inovelo?", "Oi Novelo, lembra de comprar pão"))
            assertTrue(t, WakeCheck.said(t))
        // And for look-alikes, a TV, a talk.
        for (t in listOf("novela", "Novela.", "A novela das nove", "novidade", "nove horas", "modelo", "no vento", "Marcelo", "novembro", "noveno", "-", ""))
            assertFalse(t, WakeCheck.said(t))
    }

    @Test fun itAsksTheNoveloHearingWithTheHintAndAWav() = runTest {
        var sent: JsonObject? = null
        val check = WakeCheck { body -> sent = body; "Novelo." }
        assertEquals(WakeCheck.Heard.YES, check.heard(ShortArray(22_400) { (it % 50).toShort() }))
        val body = sent!!
        assertEquals("Novelo.", body["prompt"]!!.jsonPrimitive.content)
        val audio = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray.last().jsonObject["input_audio"]!!.jsonObject
        assertEquals("wav", audio["format"]!!.jsonPrimitive.content)
        val wav = java.util.Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(44 + 22_400 * 2, wav.size)
        assertEquals(WakeCheck.Heard.NO, WakeCheck { "Novela." }.heard(ShortArray(1280)))
        // The server down or slow: it can't say (GPT-Live's transcript decides then).
        assertEquals(WakeCheck.Heard.UNKNOWN, WakeCheck { error("offline") }.heard(ShortArray(1280)))
        assertEquals(WakeCheck.Heard.UNKNOWN, WakeCheck { delay(10_000); "Novelo" }.heard(ShortArray(1280)))
    }
}
