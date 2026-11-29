package com.villamediana.novelo.wake

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/** One open socket to the server's "ao vivo" (/v1/live): text frames are JSON, binary frames raw PCM16 at 16 kHz. */
interface LiveLink {
    fun send(text: String): Boolean
    fun send(bytes: ByteArray): Boolean
    fun close()
}

/** What the socket tells the call. */
interface LiveEvents {
    fun opened()
    fun text(text: String)
    fun binary(bytes: ByteArray)
    /** It closed or never opened; [code]: the server's error code when it said one ("plan", "quota", "busy"…). */
    fun closed(code: String?, message: String?)
}

/** Opens the socket (signed, through the Novelo's server); the answer comes through [LiveEvents]. */
fun interface LiveDialer {
    fun dial(events: LiveEvents): LiveLink
}

/** Where its voice comes out (the phone's speaker, earphones), 16 kHz mono. */
interface CallSound {
    fun play(pcm: ShortArray)
    /** All that was given has been heard. */
    fun drained(): Boolean
    fun stop()
    /** Earphones on: nothing it says comes back into the microphone. */
    val headset: Boolean
}

/** The words the session is opened with, in the app's language. */
data class LiveWords(
    val instructions: String,
    /** Appended right after the start when she paused after "Novelo": it says just "Oi". */
    val greet: String,
    /** Said when her words didn't come through, and when the Mind takes longer than the call should wait. */
    val notHeard: String,
    val stillGoing: String,
    val voice: String = "marin",
    /**
     * Its own "Oi" (recorded once from GPT-Live, the same voice), played on the phone right away — the session
     * takes ~1 s to open and ~1 s more to speak. Null: GPT-Live says it ([greet]) once the session is on.
     */
    val greetAudio: ShortArray? = null,
)

/**
 * A voice command (1.85): "Novelo" was heard; GPT-Live takes the conversation — it says "Oi", listens,
 * knows when she is done, hands the work to the app (the normal path: [ask] runs the Mind, the same as
 * something written) and says the result; then the call ends by itself. Every second of it is billed, so
 * it never stays open for nothing: a short silence after the result, a longer one when nothing was asked,
 * and the server's own limit on top.
 *
 * Everything runs in order on one coroutine (events in a channel), so the rules read top to bottom.
 */
class LiveCall(
    private val scope: CoroutineScope,
    private val dialer: LiveDialer,
    private val words: LiveWords,
    private val sound: CallSound,
    /** The Mind, given what she asked: the words to say back. */
    private val ask: suspend (String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ended: (End) -> Unit = {},
    /** "Novelo" is sure (said, or confirmed by GPT-Live's own transcript): the service buzzes then. */
    private val confirmed: () -> Unit = {},
) {
    /** How it ended: [code] null is a normal end (the conversation was over); else the server's reason. */
    data class End(val code: String?, val message: String?, val asked: Int)

    private sealed interface Ev {
        data object Opened : Ev
        data class Text(val text: String) : Ev
        data class Audio(val pcm: ByteArray) : Ev
        data class Closed(val code: String?, val message: String?) : Ev
        data class Mic(val chunk: ShortArray) : Ev
        data object Wake : Ev
        data object HangUp : Ev
        data object Tick : Ev
        data class Gather(val id: String, val offset: Long) : Ev
        data class Done(val id: String, val words: String) : Ev
        data object Greet : Ev
    }

    private class Piece(val start: Long, val end: Long, val text: String)

    private val events = Channel<Ev>(Channel.UNLIMITED)
    private var link: LiveLink? = null
    private var job: Job? = null
    private var ticker: Job? = null

    @Volatile var active = false
        private set

    // ── state, touched only by the loop ──
    private var t0 = 0L
    private var ready = false
    private var closing = false
    private var closingAt = 0L
    private var finished = false
    private val early = ArrayList<ShortArray>()
    private var spokeSinceWake = false
    private val heard = ArrayList<Piece>()
    private var cut = -1L
    private var pending = 0
    private var workSince = 0L
    private var asked = 0
    private var results = 0
    private var lastUser = 0L
    private var lastModel = Long.MIN_VALUE / 2
    private var lastResult = 0L
    private var userEver = false
    private var noise = 120.0
    private var voicedRun = 0
    private var micSinceWake = 0
    private var greeted = false
    /** A score in the doubtful band: until GPT-Live's transcript shows the word, nothing is heard or said. */
    private var verifying = false
    private var readyAt = 0L

    /**
     * Starts the call. [preroll]: what the microphone heard from the word on (what she may have said at once).
     * [sure] false: the score was in the doubtful band — the session opens quietly and the word is looked for in
     * GPT-Live's transcript of the preroll; not there in a couple of seconds, it ends without a sound (~3 s billed).
     */
    fun start(preroll: List<ShortArray>, sure: Boolean = true, spoke: Boolean? = null) {
        if (active) return
        active = true
        verifying = !sure
        if (sure) confirmed()
        // Already known (the server looked at the word while she went on, or not): no waiting for the microphone.
        if (spoke != null) {
            spokeSinceWake = spoke
            micSinceWake = GREET_AFTER
        }
        t0 = clock()
        lastUser = t0
        // The word itself (and what came just before): it goes first, so GPT-Live hears she called it. Whether
        // she kept talking after it (a command in one breath: no "Oi") the microphone says from here on.
        early += preroll
        job = scope.launch { loop() }
        if (spoke == false && sure) events.trySend(Ev.Greet)
        ticker = scope.launch { while (true) { delay(TICK_MS); events.trySend(Ev.Tick) } }
        link = dialer.dial(object : LiveEvents {
            override fun opened() { events.trySend(Ev.Opened) }
            override fun text(text: String) { events.trySend(Ev.Text(text)) }
            override fun binary(bytes: ByteArray) { events.trySend(Ev.Audio(bytes)) }
            override fun closed(code: String?, message: String?) { events.trySend(Ev.Closed(code, message)) }
        })
    }

    /** Every 80 ms of microphone (1280 samples), from the service's audio thread. */
    fun mic(chunk: ShortArray) { if (active) events.trySend(Ev.Mic(chunk)) }

    /** "Novelo" again while the call is on: it is the same conversation (nothing new is opened). */
    fun wake() { if (active) events.trySend(Ev.Wake) }

    fun hangUp() { if (active) events.trySend(Ev.HangUp) }

    private suspend fun loop() {
        for (e in events) {
            if (finished) break
            when (e) {
                Ev.Opened -> sendJson(buildJsonObject {
                    put("type", "start"); put("instructions", words.instructions); put("voice", words.voice); put("rate", RATE)
                })
                is Ev.Text -> onText(e.text)
                is Ev.Audio -> onAudio(e.pcm)
                is Ev.Mic -> {
                    onMic(e.chunk)
                    // A moment after "Novelo" (~0.25 s): she didn't go on talking → its "Oi", from the phone, at once.
                    if (++micSinceWake == GREET_AFTER && !spokeSinceWake && !greeted && !verifying) greetHere()
                }
                Ev.Wake -> lastUser = clock()
                Ev.Greet -> if (!greeted && !verifying) greetHere()
                Ev.HangUp -> close()
                Ev.Tick -> tick()
                is Ev.Gather -> gather(e.id, e.offset)
                is Ev.Done -> {
                    pending--
                    lastResult = clock()
                    results++
                    sendJson(buildJsonObject {
                        put("type", "session.commentary.append"); put("delegation_id", e.id); put("content", e.words.take(MAX_SAY))
                    })
                }
                // Hung up as asked, or by the server; before it was ready it is a failure (with the server's reason).
                is Ev.Closed -> finish(if (closing) null else e.code ?: if (ready) null else "busy", e.message)
            }
        }
    }

    private fun onText(text: String) {
        val e = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        when (e.str("type")) {
            "novelo.ready" -> {
                ready = true
                readyAt = clock()
                if (!spokeSinceWake && !greeted && !verifying && words.greetAudio == null) sendJson(buildJsonObject {
                    put("type", "session.instructions.append"); put("delegation_id", JsonNull); put("content", words.greet)
                })
                // What was heard while it opened (her command, if she didn't wait), at once.
                for (c in early) link?.send(pcm(c))
                early.clear()
            }
            "session.input_transcript.delta" -> {
                val start = e.long("start_ms") ?: return
                heard += Piece(start, e.long("end_ms") ?: start, e.str("delta").orEmpty())
                lastUser = clock()
                userEver = true
                // The doubtful word, looked for in what GPT-Live heard at the start (the preroll).
                if (verifying && CALLED_WORD.containsMatchIn(heard.filter { it.start < VERIFY_SPAN_MS }.joinToString("") { it.text })) {
                    verifying = false
                    confirmed()
                    if (!spokeSinceWake) greetHere().also { if (words.greetAudio == null) sendJson(buildJsonObject {
                        put("type", "session.instructions.append"); put("delegation_id", JsonNull); put("content", words.greet)
                    }) }
                }
            }
            "session.output_transcript.delta" -> lastModel = clock()
            "session.delegation.created" -> {
                val id = (e["delegation"] as? JsonObject)?.str("id") ?: return
                val offset = e.long("offset_ms") ?: Long.MAX_VALUE
                pending++
                workSince = clock()
                // Its last words may still be on their way: a moment for them, then what she asked is read.
                scope.launch { delay(GATHER_MS); events.trySend(Ev.Gather(id, offset)) }
            }
            "novelo.error" -> finish(e.str("code") ?: "busy", e.str("message"))
            "error" -> if (!ready) finish((e["error"] as? JsonObject)?.str("code") ?: "refused", (e["error"] as? JsonObject)?.str("message"))
            // The server ends it (too long, another call of hers): its last words still come, then the close.
            "novelo.ending" -> if (!closing) { closing = true; closingAt = clock() }
            "session.closed" -> finish(null, null)
        }
    }

    /** What she asked since the last work handed over, in her words (the word that called it left out). */
    private fun gather(id: String, offset: Long) {
        val mine = heard.filter { it.start > cut && it.start <= offset + LATE_MS }
        if (mine.isNotEmpty()) cut = mine.maxOf { it.start }
        val said = clean(mine.joinToString("") { it.text })
        if (said.isBlank()) {
            events.trySend(Ev.Done(id, words.notHeard))
            return
        }
        asked++
        scope.launch {
            val reply = withTimeoutOrNull(WORK_MAX_MS) { runCatching { ask(said) }.getOrNull() } ?: words.stillGoing
            events.trySend(Ev.Done(id, reply))
        }
    }

    private fun onAudio(bytes: ByteArray) {
        val pcm = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
        // Not confirmed yet: whatever it says (to a TV, to someone else) isn't heard.
        if (verifying) return
        if (rms(pcm) > MODEL_VOICE) lastModel = clock()
        if (!closing || clock() - closingAt < CLOSE_WAIT_MS) sound.play(pcm)
    }

    private fun onMic(chunk: ShortArray) {
        val now = clock()
        // Out loud (no earphones), its own voice would come back in: while it speaks, silence goes instead.
        val echo = !sound.headset && now - lastModel < ECHO_TAIL_MS
        if (!echo && voiced(chunk, learn = true)) {
            lastUser = now
            if (!ready) spokeSinceWake = true
        }
        if (!ready) {
            if (early.size < EARLY_MAX) early += if (echo) ShortArray(chunk.size) else chunk
            return
        }
        if (closing) return
        link?.send(if (echo) ByteArray(chunk.size * 2) else pcm(chunk))
    }

    /** Its "Oi" from the phone (the session may still be opening). Without the recording, GPT-Live says it when ready. */
    private fun greetHere() {
        val oi = words.greetAudio ?: return
        greeted = true
        sound.play(oi)
        // Counted as its talk (the echo and the silence rules), for as long as the word lasts.
        lastModel = clock() + oi.size * 1000L / RATE
    }

    /** The rules that end it — each second costs. */
    private fun tick() {
        val now = clock()
        if (closing) {
            if (now - closingAt > CLOSE_WAIT_MS) finish(null, null)
            return
        }
        if (!ready) {
            if (now - t0 > READY_MS) finish(if (verifying) UNHEARD else "busy", null)
            return
        }
        if (verifying) {
            // Nobody called it: it ends quietly.
            if (now - readyAt > VERIFY_MS) { closing = true; closingAt = now; sendJson(buildJsonObject { put("type", "session.close") }); finish(UNHEARD, null) }
            return
        }
        if (pending > 0) {
            if (now - workSince > WORK_MAX_MS + 5_000) close()
            return
        }
        // A result just sent takes a moment to be spoken: until its voice is heard, that moment counts as talk.
        val resultAt = if (results > 0 && lastModel < lastResult) lastResult + RESULT_GRACE_MS else 0L
        val quietFor = now - maxOf(lastUser, lastModel, resultAt)
        val enough = when {
            results > 0 -> AFTER_RESULT_MS
            userEver -> AFTER_TALK_MS
            else -> NOTHING_SAID_MS
        }
        if (quietFor >= enough) close()
    }

    private fun close() {
        if (closing || finished) return
        closing = true
        closingAt = clock()
        if (ready) sendJson(buildJsonObject { put("type", "session.close") }) else finish(null, null)
    }

    private fun finish(code: String?, message: String?) {
        if (finished) return
        finished = true
        active = false
        ticker?.cancel()
        scope.launch {
            // What it was saying is heard to the end (a couple of seconds at most), then the sound stops.
            withTimeoutOrNull(DRAIN_MS) { while (!sound.drained()) delay(50) }
            sound.stop()
            runCatching { link?.close() }
            ended(End(code, message, asked))
            job?.cancel()
        }
    }

    private fun sendJson(o: JsonObject) { link?.send(o.toString()) }

    /** A voice near the microphone: louder than the room's noise for a little while (the noise learned as it goes). */
    private fun voiced(chunk: ShortArray, learn: Boolean): Boolean {
        val r = rms(chunk)
        val loud = r > max(noise * 3.0, MIN_VOICE)
        if (learn) {
            // The noise floor follows the quietest moments (fast down, slow up).
            noise = if (r < noise) noise * 0.8 + r * 0.2 else noise * 0.995 + r * 0.005
            voicedRun = if (loud) voicedRun + 1 else 0
            return voicedRun >= 2
        }
        return loud
    }

    companion object {
        const val RATE = 16000
        /** The end of a doubtful wake that GPT-Live's transcript didn't confirm: no buzz, no word. */
        const val UNHEARD = "unheard"
        /** How long after ready the transcript may take to show the word, and how far into the session it looks. */
        const val VERIFY_MS = 2_600L
        const val VERIFY_SPAN_MS = 2_500L
        /** "Novelo" as a transcript may write it ("Novelo", "novela", "No velo", "Nobelo", "Novel"). */
        val CALLED_WORD = Regex("""\bno\s?[vb]e+l""", RegexOption.IGNORE_CASE)
        const val TICK_MS = 200L
        /** From "Novelo" to the server ready (the call costs nothing until then, but she waits). */
        const val READY_MS = 10_000L
        /** After the result was said: this much silence (hers and its) and it hangs up. */
        const val AFTER_RESULT_MS = 2_500L
        /** Talking without anything asked of the app ("obrigado", a question it answered itself). */
        const val AFTER_TALK_MS = 4_000L
        /** "Oi" and nothing more: she called by mistake, or changed her mind. */
        const val NOTHING_SAID_MS = 6_000L
        /** The result goes in and takes a moment to be spoken: no hanging up in that moment. */
        const val RESULT_GRACE_MS = 2_000L
        /** The Mind's answer, at most (it keeps going in the app after this; the call says so). */
        const val WORK_MAX_MS = 40_000L
        /** Its last transcript pieces may come a little after the work is handed over. */
        const val GATHER_MS = 350L
        const val LATE_MS = 400L
        const val ECHO_TAIL_MS = 350L
        const val CLOSE_WAIT_MS = 3_000L
        const val DRAIN_MS = 2_500L
        /** Microphone chunks after "Novelo" before deciding on the "Oi" (3 × 80 ms). */
        const val GREET_AFTER = 3
        /** About 10 s of audio kept while it opens. */
        const val EARLY_MAX = 125
        const val MIN_VOICE = 300.0
        const val MODEL_VOICE = 250.0
        /** What goes in a result (GPT-Live takes up to ~500 tokens per append). */
        const val MAX_SAY = 1_800

        private val CALLED = Regex("""^\s*(?:(?:ei|oi|ô|o|ok|hey|hola)[,!.]?\s+)?(?:novelo|novel[ao]|nobelo)[\s,.!?:;-]*""", RegexOption.IGNORE_CASE)

        /** Her words without the call ("Novelo, lembra…" → "lembra…"). */
        fun clean(said: String): String = said.trim().replace(CALLED, "").trim()

        fun pcm(chunk: ShortArray): ByteArray {
            val b = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.asShortBuffer().put(chunk)
            return b.array()
        }

        fun rms(x: ShortArray): Double {
            if (x.isEmpty()) return 0.0
            var s = 0.0
            for (v in x) s += v.toDouble() * v
            return sqrt(s / x.size)
        }

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    }
}
