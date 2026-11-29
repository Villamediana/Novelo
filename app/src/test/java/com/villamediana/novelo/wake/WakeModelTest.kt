package com.villamediana.novelo.wake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The listener on the phone gives the numbers the Python that trained it gives (tools/wake: features.py,
 * fixture.py — onnxruntime and numpy, nothing shared with this Kotlin): block by block the newest
 * embedding and the score. Plain JVM, no Android.
 */
class WakeModelTest {
    private fun bytes(name: String) = javaClass.classLoader!!.getResourceAsStream("wake/$name")!!.readBytes()

    private fun wav(name: String): ShortArray {
        val b = bytes(name)
        val pcm = ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(pcm.remaining()).also { pcm.get(it) }
    }

    private fun check(model: String, fixture: String, scoreTol: Double) {
        val weights = WakeWeights(bytes(model))
        val expected = Json.parseToJsonElement(String(bytes("$fixture.json"))).jsonObject
        val scores = expected["scores"]!!.jsonArray.map { it.jsonPrimitive.double }
        val heads = expected["emb_head"]!!.jsonArray
        val x = wav("$fixture.wav")
        val listener = WakeListener(weights, quiet = -1.0)
        var compared = 0
        var worstEmb = 0.0
        var worstScore = 0.0
        val t0 = System.nanoTime()
        for (b in 0 until expected["blocks"]!!.jsonPrimitive.int) {
            val score = listener.feed(x.copyOfRange(b * 1280, (b + 1) * 1280))
            val head = heads[b]
            if (head is JsonNull) continue
            val e = listener.newest
            (head as JsonArray).forEachIndexed { i, v -> worstEmb = maxOf(worstEmb, abs(e[i] - v.jsonPrimitive.double)) }
            worstScore = maxOf(worstScore, abs(score - scores[b]))
            compared++
        }
        val ms = (System.nanoTime() - t0) / 1e6
        println("wake $fixture: $compared windows, worst embedding diff $worstEmb, worst score diff $worstScore, ${"%.2f".format(ms / (x.size / 1280))} ms per 80 ms block")
        assertTrue(compared > 20)
        assertTrue("embedding off by $worstEmb", worstEmb < 0.02)
        assertTrue("score off by $worstScore", worstScore < scoreTol)
    }

    @Test fun theMelFramesTheEmbeddingAndTheScoreAreThePythonOnes() = check("wake_random.bin", "parity_random", 2e-3)

    /** The model in the app (assets/wake.bin), on a held-out natural voice saying "Novelo": the same numbers, and it fires. */
    @Test fun theAppsModelGivesThePythonScoresAndHearsNovelo() {
        val assets = java.io.File("src/main/assets/wake.bin").takeIf { it.isFile } ?: java.io.File("app/src/main/assets/wake.bin")
        val weights = WakeWeights(assets.readBytes())
        val expected = Json.parseToJsonElement(String(bytes("novelo_real.json"))).jsonObject["scores"]!!.jsonArray.map { it.jsonPrimitive.double }
        val x = wav("novelo_real.wav")
        val listener = WakeListener(weights, quiet = -1.0)
        var run = 0
        var fired = false
        for (b in expected.indices) {
            val score = listener.feed(x.copyOfRange(b * 1280, (b + 1) * 1280))
            assertEquals(expected[b], score.toDouble(), 2e-3)
            run = if (score >= WakeService.THRESHOLD) run + 1 else 0
            if (b < 40 && run >= WakeService.PATIENCE) fired = true
        }
        assertTrue("\"Novelo\" didn't fire", fired)
    }

    /** How long one 80 ms block takes, once warm (on the phone it is slower than this JVM: a few times). */
    @Test fun eachBlockIsCheapOnceWarm() {
        val weights = WakeWeights(bytes("wake_random.bin"))
        val x = wav("parity_random.wav")
        val listener = WakeListener(weights, quiet = -1.0)
        val blocks = x.size / 1280
        var ms = 0.0
        for (round in 0 until 6) {
            val t0 = System.nanoTime()
            for (b in 0 until blocks) listener.feed(x.copyOfRange(b * 1280, (b + 1) * 1280))
            if (round >= 2) ms += (System.nanoTime() - t0) / 1e6
        }
        val each = ms / (4 * blocks)
        println("wake speed: %.2f ms per 80 ms block (warm, always computing)".format(each))
        assertTrue("too slow: $each ms", each < 40.0)
    }

    @Test fun aSteadyNoiseCostsNothingButAVoiceOverItIsHeard() {
        val weights = WakeWeights(bytes("wake_random.bin"))
        val gated = WakeListener(weights)
        val rnd = java.util.Random(7)
        // 15 s of a steady hiss (a fan) at ~ −45 dBFS: after the first seconds, nothing is computed.
        fun hiss() = ShortArray(1280) { (rnd.nextGaussian() * 180).toInt().toShort() }
        repeat(150) { gated.feed(hiss()) }
        val before = gated.computed
        repeat(62) { gated.feed(hiss()) }
        assertEquals(before, gated.computed)
        // A voice over it (the fixture, louder than the hiss): computed again.
        val x = wav("parity_random.wav")
        for (b in 0 until x.size / 1280) {
            val h = hiss()
            gated.feed(ShortArray(1280) { i -> (x[b * 1280 + i] * 8 + h[i]).coerceIn(-32768, 32767).toShort() })
        }
        assertTrue(gated.computed > before + 10)
    }

    @Test fun quietCostsNothingAndTheScoreAfterItIsTheSame() {
        val weights = WakeWeights(bytes("wake_random.bin"))
        val x = wav("parity_random.wav")
        val gated = WakeListener(weights)
        val always = WakeListener(weights, quiet = -1.0)
        val silence = ShortArray(1280)
        // Five seconds of silence: nothing computed by the one that gates.
        repeat(62) { gated.feed(silence); always.feed(silence) }
        assertEquals(0L, gated.computed)
        assertTrue(always.computed > 0)
        // Then the voice: the same scores, block by block (the windows skipped are made from the mel frames kept).
        for (b in 0 until x.size / 1280) {
            val chunk = x.copyOfRange(b * 1280, (b + 1) * 1280)
            val a = gated.feed(chunk)
            val c = always.feed(chunk)
            if (a != 0f) assertEquals(c, a, 1e-6f)
        }
        assertTrue(gated.computed > 10)
    }
}
