package com.villamediana.novelo.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * "Novelo" heard on the phone (1.85.1): a livekit-wakeword model (Apache 2.0; a pretrained wake-word encoder
 * conditioned on the phrase and fine-tuned on "Novelo", tools/wake). One stateful streaming ONNX file: every
 * 80 ms (1280 samples at 16 kHz) it takes the new audio and its own state, and gives a score 0..1 calibrated so
 * that 0.5 means about half a false alarm an hour. A few ms a step on a phone's core; nothing leaves the phone.
 */
class WakeOnnx(model: ByteArray) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        model,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
            // onnxruntime on arm64 can take KleidiAI kernels that give wrong results for batch-1 convolutions
            // (livekit-wakeword's own client turns them off the same way).
            runCatching { addConfigEntry("mlas.disable_kleidiai", "1") }
        },
    )
    private val names = session.inputNames.filter { it != "chunk" }
    private var state: Map<String, OnnxTensor> = names.associateWith { zeros(it) }
    private val chunk = FloatArray(CHUNK)
    /** The state after two seconds of silence: where every stream starts in training, and where quiet leaves it. */
    private val warm: Map<String, OnnxTensor>
    private var quietBlocks = 0
    private var asleep = false

    /** How many 80 ms steps really ran the model (the tests and the battery look at it). */
    var ran = 0L
        private set

    init {
        repeat(WARMUP) { step(ShortArray(CHUNK)) }
        warm = state.mapValues { copy(it.value) }
    }

    /**
     * The score of the newest 80 ms (exactly [CHUNK] samples, 16 kHz mono). A room in silence costs nothing:
     * after [QUIET_BLOCKS] quiet steps the model stops running, and when sound comes back it starts again from the
     * state silence gives (what two seconds of silence leave it in, as in training).
     */
    fun feed(pcm: ShortArray): Float {
        require(pcm.size == CHUNK)
        var sum = 0.0
        for (v in pcm) sum += v.toDouble() * v
        val quiet = kotlin.math.sqrt(sum / CHUNK) < QUIET
        quietBlocks = if (quiet) quietBlocks + 1 else 0
        if (quietBlocks > QUIET_BLOCKS) {
            asleep = true
            return 0f
        }
        if (asleep) {
            asleep = false
            state.values.forEach { it.close() }
            state = warm.mapValues { copy(it.value) }
        }
        ran++
        return step(pcm)
    }

    private fun step(pcm: ShortArray): Float {
        for (i in 0 until CHUNK) chunk[i] = pcm[i] / 32768f
        OnnxTensor.createTensor(env, FloatBuffer.wrap(chunk), longArrayOf(1, CHUNK.toLong())).use { x ->
            session.run(state + ("chunk" to x)).use { out ->
                val score = (out[0].value as FloatArray)[0]
                // The new state: copied out of the results (they are freed when closed).
                val next = names.associateWith { n -> copy(out.get("${n}_out").get() as OnnxTensor) }
                state.values.forEach { it.close() }
                state = next
                return score
            }
        }
    }

    private fun zeros(name: String): OnnxTensor {
        val info = session.inputInfo[name]!!.info as ai.onnxruntime.TensorInfo
        val shape = info.shape
        val n = shape.fold(1L) { a, b -> a * b }.toInt()
        return if (info.type == ai.onnxruntime.OnnxJavaType.INT64) OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n)), shape)
        else OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(n)), shape)
    }

    private fun copy(t: OnnxTensor): OnnxTensor {
        val shape = t.info.shape
        return if (t.info.type == ai.onnxruntime.OnnxJavaType.INT64) {
            val b = t.longBuffer
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(b.remaining()).also { b.get(it) }), shape)
        } else {
            val b = t.floatBuffer
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(b.remaining()).also { b.get(it) }), shape)
        }
    }

    override fun close() {
        state.values.forEach { it.close() }
        warm.values.forEach { it.close() }
        session.close()
    }

    companion object {
        const val CHUNK = 1280
        const val WARMUP = 25
        /** RMS (of 32768) under which a step is quiet: ~ −62 dBFS, far under a voice. */
        const val QUIET = 26.0
        /** Quiet this long (2 s, the warm-up's length) and the model sleeps until sound. */
        const val QUIET_BLOCKS = 25
    }
}
