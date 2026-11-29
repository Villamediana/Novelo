package com.villamediana.novelo.wake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The model in the app (assets/wake/novelo.onnx) through the app's own code gives the scores livekit-wakeword's
 * Python client gives (tools/wake/fixture_onnx.py), 80 ms by 80 ms, on a held-out natural voice saying "Novelo";
 * and it fires there. Plain JVM: the desktop ONNX Runtime, the same API as the phone's.
 */
class WakeOnnxTest {
    private fun model(): ByteArray = (File("src/main/assets/${WakeService.MODEL}").takeIf { it.isFile } ?: File("app/src/main/assets/${WakeService.MODEL}")).readBytes()

    private fun wav(name: String): ShortArray {
        val b = javaClass.classLoader!!.getResourceAsStream("wake/$name")!!.readBytes()
        val pcm = ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(pcm.remaining()).also { pcm.get(it) }
    }

    @Test fun theAppsModelGivesThePythonScoresAndHearsNovelo() {
        val expected = Json.parseToJsonElement(String(javaClass.classLoader!!.getResourceAsStream("wake/novelo_real.json")!!.readBytes()))
            .jsonObject["scores"]!!.jsonArray.map { it.jsonPrimitive.double }
        val x = wav("novelo_real.wav")
        WakeOnnx(model()).use { wake ->
            var worst = 0.0
            var best = 0f
            var run = 0
            var longest = 0
            val t0 = System.nanoTime()
            for (b in expected.indices) {
                val s = wake.feed(x.copyOfRange(b * 1280, (b + 1) * 1280))
                worst = maxOf(worst, abs(s - expected[b]))
                best = maxOf(best, s)
                run = if (s >= WakeService.THRESHOLD) run + 1 else 0
                longest = maxOf(longest, run)
            }
            val ms = (System.nanoTime() - t0) / 1e6 / expected.size
            println("wake onnx: worst score diff $worst, best score $best, %.2f ms per 80 ms".format(ms))
            assertTrue("score off by $worst", worst < 1e-3)
            assertTrue("\"Novelo\" scored only $best", best >= expected.max().toFloat() - 1e-3f)
            // And the service's rule wakes on it.
            assertTrue("over the line only $longest blocks in a row", longest >= WakeService.PATIENCE)
        }
    }

    @Test fun silenceStaysQuietAndCostsNothingAndAVoiceAfterItIsHeardTheSame() {
        val x = wav("novelo_real.wav")
        val expected = Json.parseToJsonElement(String(javaClass.classLoader!!.getResourceAsStream("wake/novelo_real.json")!!.readBytes()))
            .jsonObject["scores"]!!.jsonArray.map { it.jsonPrimitive.double }
        WakeOnnx(model()).use { wake ->
            var top = 0f
            // A minute of a silent room: the model runs only the first two seconds.
            repeat(750) { top = maxOf(top, wake.feed(ShortArray(1280))) }
            assertTrue("silence scored $top", top < WakeService.THRESHOLD)
            assertTrue("ran ${wake.ran} times in silence", wake.ran <= WakeOnnx.QUIET_BLOCKS + 1)
            // Then the voice: it wakes from the state silence leaves it in, and "Novelo" scores as from a fresh start.
            var best = 0f
            for (b in expected.indices) best = maxOf(best, wake.feed(x.copyOfRange(b * 1280, (b + 1) * 1280)))
            assertEquals(expected.max(), best.toDouble(), 0.02)
        }
    }
}
