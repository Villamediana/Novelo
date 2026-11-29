package com.villamediana.novelo.wake

import com.villamediana.novelo.mind.chatBody
import com.villamediana.novelo.server.NoveloServer
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The second ear (1.85): the phone's detector is quick and never misses much, but alone it would also open
 * conversations for a TV or a talk nearby. Before anything is said or billed by the minute, ~1.4 s around the
 * word goes to the Novelo's server to be written down — the same "hear" every recording uses, with the hint
 * that "Novelo" may be said (~US$ 0,0001 a look) — and only "Novelo" in it opens the conversation. "Novela"
 * is not "Novelo" (the TV says it all evening).
 */
class WakeCheck(private val transcribe: suspend (body: JsonObject) -> String) {
    constructor(server: NoveloServer) : this({ body -> server.ask("hear", body).text })

    /** What came of a look: the word was said, it wasn't, or the server couldn't say (offline, its limit). */
    enum class Heard { YES, NO, UNKNOWN }

    suspend fun heard(audio: ShortArray): Heard {
        val body = JsonObject(chatBody(ASK, "", audio = wav(audio)) + ("prompt" to JsonPrimitive(HINT)))
        val text = withTimeoutOrNull(WAIT_MS) { runCatching { transcribe(body) }.getOrNull() } ?: return Heard.UNKNOWN
        return if (said(text)) Heard.YES else Heard.NO
    }

    companion object {
        const val WAIT_MS = 4_000L
        const val HINT = "Novelo."
        const val ASK = "Transcribe exactly what is said in this recording, in the language it is spoken " +
            "(Portuguese, Spanish or English; they may come mixed). Write only the transcription: no comments, " +
            "no translation, no quotes. If nothing is said, answer only with a dash (-)."

        /**
         * "Novelo" as a transcription writes it — "Novelo", "No velo", "Nobelo", "novelu", "Novel" — but never
         * "novela" (measured on held-out voices: 90% of the natural ones pass, 1 look-alike in 48).
         */
        private val WORD = Regex("""(?:^|[^\p{L}\d]|i)n[oôu]\s?[vb][eéê]+\s?l+(?:[ouú]s?)?(?![\p{L}\d])""", RegexOption.IGNORE_CASE)

        fun said(text: String): Boolean = WORD.containsMatchIn(text)

        /** 16 kHz mono PCM16 as a WAV file. */
        fun wav(pcm: ShortArray): ByteArray {
            val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(pcm) }.array()
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray()).put("fmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(data.size)
            return ByteArrayOutputStream().apply { write(h.array()); write(data) }.toByteArray()
        }
    }
}
