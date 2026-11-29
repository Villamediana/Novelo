package com.villamediana.novelo.wake

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Novelo" heard on the phone, with nothing leaving it: openWakeWord's way (Google's speech embedding,
 * Apache 2.0) with our own small classifier on top, all in plain Kotlin — no native library, the same
 * numbers as the Python that trained it (WakeModelTest checks them against fixtures made there).
 *
 * Every 80 ms (1280 samples at 16 kHz): 8 mel frames; the embedding of the newest 76 frames (0.76 s);
 * the classifier on the last 16 embeddings (1.3 s) gives a score 0..1. The embedding is a stack of small
 * convolutions; computed lazily layer by layer with absolute frame numbers, each new 80 ms costs only the
 * new columns (~12 million operations instead of ~84).
 *
 * The weights: assets/wake.bin, written by tools/wake (oww_ref.py export).
 */
class WakeWeights(bytes: ByteArray) {
    val window: FloatArray
    val mel: FloatArray // [257][32]
    val layers: List<Layer>
    val frames: Int
    val classifier: List<Op>

    sealed interface Layer
    class Conv(
        val out: Int, val inp: Int, val kt: Int, val kf: Int, val padF: Int,
        val relu: Boolean, val affineA: FloatArray?, val affineB: FloatArray?, val leaky: Float, val floor: Float?,
        /** [out][in][kt][kf], as the model had them. */
        val w: FloatArray, val b: FloatArray,
    ) : Layer
    class Pool(val pt: Int, val pf: Int) : Layer

    sealed interface Op
    class Dense(val inp: Int, val out: Int, val w: FloatArray, val b: FloatArray) : Op
    class Norm(val n: Int, val eps: Float, val g: FloatArray, val b: FloatArray) : Op
    data object Relu : Op
    data object Sigmoid : Op

    init {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4).also { buf.get(it) }
        require(String(magic) == "NWAK") { "not a wake model" }
        require(buf.int == 1) { "unknown wake model version" }
        fun floats(n: Int) = FloatArray(n).also { buf.asFloatBuffer().get(it); buf.position(buf.position() + 4 * n) }
        window = floats(512)
        mel = floats(257 * 32)
        val n = buf.int
        layers = List(n) {
            when (buf.int) {
                2 -> Pool(buf.int, buf.int)
                1 -> {
                    val o = buf.int; val c = buf.int; val kt = buf.int; val kf = buf.int; val pad = buf.int; val flags = buf.int
                    val leaky = buf.float; val floor = buf.float
                    val w = floats(o * c * kt * kf); val b = floats(o)
                    val a = if (flags and 2 != 0) floats(o) else null
                    val bb = if (flags and 2 != 0) floats(o) else null
                    Conv(o, c, kt, kf, pad, flags and 1 != 0, a, bb, if (flags and 4 != 0) leaky else 0f, if (flags and 8 != 0) floor else null, w, b)
                }
                else -> error("bad layer")
            }
        }
        frames = buf.int
        val ops = buf.int
        classifier = List(ops) {
            when (buf.int) {
                1 -> { val i = buf.int; val o = buf.int; Dense(i, o, floats(o * i), floats(o)) }
                2 -> { val k = buf.int; val eps = buf.float; Norm(k, eps, floats(k), floats(k)) }
                3 -> Relu
                4 -> Sigmoid
                else -> error("bad op")
            }
        }
    }
}

/** The mel frames of one 80 ms block: 1280 new samples and the 480 before them → 8 frames of 32 bands. */
class MelBlock(private val weights: WakeWeights) {
    private val re = DoubleArray(512)
    private val im = DoubleArray(512)
    private val power = DoubleArray(257)
    private val out = Array(8) { FloatArray(32) }
    private val cosT = DoubleArray(256) { cos(-2.0 * Math.PI * it / 512) }
    private val sinT = DoubleArray(256) { sin(-2.0 * Math.PI * it / 512) }
    private val rev = IntArray(512) { Integer.reverse(it) ushr (32 - 9) }

    /** [x]: 1760 samples (480 + 1280). The frames are clipped at their block's loudest − 80 dB, as in training. */
    fun frames(x: ShortArray): Array<FloatArray> {
        var top = -1e9
        val db = Array(8) { DoubleArray(32) }
        for (k in 0 until 8) {
            val at = k * 160
            for (i in 0 until 512) {
                val j = rev[i]
                re[j] = x[at + i] * weights.window[i].toDouble()
                im[j] = 0.0
            }
            fft()
            for (b in 0..256) power[b] = re[b] * re[b] + im[b] * im[b]
            for (m in 0 until 32) {
                var s = 0.0
                for (b in 0..256) {
                    val w = weights.mel[b * 32 + m]
                    if (w != 0f) s += power[b] * w
                }
                val v = 10.0 * log10(max(s, 1e-10))
                db[k][m] = v
                if (v > top) top = v
            }
        }
        val floor = top - 80.0
        for (k in 0 until 8) for (m in 0 until 32) out[k][m] = (max(db[k][m], floor) / 10.0 + 2.0).toFloat()
        return out
    }

    /** In place, radix 2, on [re]/[im] already in bit-reversed order. */
    private fun fft() {
        var size = 2
        while (size <= 512) {
            val half = size / 2
            val step = 512 / size
            var start = 0
            while (start < 512) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]; val wi = sinT[k * step]
                    val a = start + k; val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += size
            }
            size *= 2
        }
    }
}

/**
 * Google's speech embedding, layer by layer, with every frame kept by its absolute number: the embedding
 * of the window starting at mel frame 8k is the last layer's frame k, and asking for it computes only what
 * no earlier window already did. Mel frames are given by absolute number too (multiples of 8 start a window).
 */
class Embedder(private val weights: WakeWeights, private val keep: Int = 256) {
    private val levels = weights.layers.size + 1
    /** Per level: frames by absolute index (index mod keep), each [channels][freq] flattened. */
    private val data = Array(levels) { arrayOfNulls<FloatArray>(keep) }
    private val tags = Array(levels) { LongArray(keep) { -1 } }
    private val shape = IntArray(levels * 2) // channels, freq
    private val scratch = HashMap<Int, FloatArray>()

    init {
        shape[0] = 1; shape[1] = 34
        for ((i, l) in weights.layers.withIndex()) {
            val c = shape[2 * i]; val f = shape[2 * i + 1]
            when (l) {
                is WakeWeights.Conv -> { shape[2 * i + 2] = l.out; shape[2 * i + 3] = f + 2 * l.padF - l.kf + 1 }
                is WakeWeights.Pool -> { shape[2 * i + 2] = c; shape[2 * i + 3] = f / l.pf }
            }
        }
    }

    val size: Int get() = shape[2 * (levels - 1)] * shape[2 * (levels - 1) + 1]

    fun putMel(t: Long, frame: FloatArray) {
        val slot = (t % keep).toInt()
        val f = data[0][slot] ?: FloatArray(34).also { data[0][slot] = it }
        f[0] = 0f; f[33] = 0f
        System.arraycopy(frame, 0, f, 1, 32)
        tags[0][slot] = t
    }

    /** The embedding of the window starting at mel frame 8k (a copy is not made: read it before the next call). */
    fun embedding(k: Long): FloatArray = frame(levels - 1, k)

    private fun frame(level: Int, t: Long): FloatArray {
        val slot = (t % keep).toInt()
        if (tags[level][slot] == t) return data[level][slot]!!
        require(level > 0) { "mel frame $t is gone" }
        val l = weights.layers[level - 1]
        val cIn = shape[2 * (level - 1)]; val fIn = shape[2 * (level - 1) + 1]
        val cOut = shape[2 * level]; val fOut = shape[2 * level + 1]
        val out = data[level][slot]?.takeIf { it.size == cOut * fOut } ?: FloatArray(cOut * fOut).also { data[level][slot] = it }
        when (l) {
            is WakeWeights.Pool -> {
                java.util.Arrays.fill(out, Float.NEGATIVE_INFINITY)
                for (i in 0 until l.pt) {
                    val x = frame(level - 1, l.pt * t + i)
                    for (c in 0 until cIn) for (f in 0 until fOut) {
                        var m = out[c * fOut + f]
                        for (j in 0 until l.pf) { val v = x[c * fIn + l.pf * f + j]; if (v > m) m = v }
                        out[c * fOut + f] = m
                    }
                }
            }
            is WakeWeights.Conv -> {
                for (o in 0 until cOut) java.util.Arrays.fill(out, o * fOut, (o + 1) * fOut, l.b[o])
                val p = l.padF
                val fPad = fIn + 2 * p
                val padded = scratch.getOrPut(cIn * fPad) { FloatArray(cIn * fPad) }
                for (i in 0 until l.kt) {
                    val x = frame(level - 1, t + i)
                    val src = if (p == 0) x else {
                        for (c in 0 until cIn) {
                            padded[c * fPad] = 0f; padded[c * fPad + fPad - 1] = 0f
                            System.arraycopy(x, c * fIn, padded, c * fPad + p, fIn)
                        }
                        padded
                    }
                    for (c in 0 until cIn) {
                        val base = c * fPad
                        for (j in 0 until l.kf) {
                            val off = base + j
                            for (o in 0 until cOut) {
                                val w = l.w[((o * cIn + c) * l.kt + i) * l.kf + j]
                                if (w == 0f) continue
                                val ob = o * fOut
                                for (f in 0 until fOut) out[ob + f] += w * src[off + f]
                            }
                        }
                    }
                }
                val a = l.affineA; val b = l.affineB; val floor = l.floor
                for (o in 0 until cOut) {
                    val ob = o * fOut
                    for (f in 0 until fOut) {
                        var v = out[ob + f]
                        if (l.relu && v < 0f) v = 0f
                        if (a != null) v = v * a[o] + b!![o]
                        if (l.leaky != 0f && v < 0f) v *= l.leaky
                        if (floor != null && v < floor) v = floor
                        out[ob + f] = v
                    }
                }
            }
        }
        tags[level][slot] = t
        return out
    }
}

/** The classifier: the last [WakeWeights.frames] embeddings in, one score (0..1) out. */
class Classifier(private val weights: WakeWeights) {
    fun score(x: FloatArray): Float {
        var v = x
        for (op in weights.classifier) {
            v = when (op) {
                is WakeWeights.Dense -> FloatArray(op.out).also { y ->
                    for (o in 0 until op.out) {
                        var s = op.b[o]
                        val row = o * op.inp
                        for (i in 0 until op.inp) s += op.w[row + i] * v[i]
                        y[o] = s
                    }
                }
                is WakeWeights.Norm -> {
                    var mean = 0.0
                    for (e in v) mean += e
                    mean /= v.size
                    var varr = 0.0
                    for (e in v) varr += (e - mean) * (e - mean)
                    varr /= v.size
                    val inv = 1.0 / sqrt(varr + op.eps)
                    FloatArray(v.size) { i -> ((v[i] - mean) * inv * op.g[i] + op.b[i]).toFloat() }
                }
                WakeWeights.Relu -> FloatArray(v.size) { i -> max(v[i], 0f) }
                WakeWeights.Sigmoid -> FloatArray(v.size) { i -> (1.0 / (1.0 + exp(-v[i].toDouble()))).toFloat() }
            }
        }
        return v[0]
    }
}

/**
 * The whole listener: [feed] 1280 samples at a time (80 ms at 16 kHz), get the score of the newest window.
 * Blocks that bring nothing new skip the network: a room in silence (under [quiet]), or a steady noise (a fan,
 * the fridge) — nothing standing ~8 dB above the quietest tenth of the last 10 s. When something does, the
 * windows that were skipped are computed from the mel frames kept, so the score is exactly what it would
 * have been — only the quiet costs nothing.
 */
class WakeListener(private val weights: WakeWeights, private val quiet: Double = QUIET) {
    private val mel = MelBlock(weights)
    private val embedder = Embedder(weights)
    private val classifier = Classifier(weights)
    private val history = ShortArray(1760)
    private var blocks = 0L
    /** The absolute number of the next mel frame (starts at 4: windows then start at multiples of 8). */
    private var next = 4L
    private var loudAt = -1000L
    private val input = FloatArray(weights.frames * 96)
    private val levels = DoubleArray(FLOOR_BLOCKS)
    private val sorted = DoubleArray(FLOOR_BLOCKS)

    /** How many windows were really computed (the tests and the battery look at it). */
    var computed = 0L
        private set

    /** The newest window's embedding, as last computed (the tests compare it with the Python that trained it). */
    val newest: FloatArray get() = input.copyOfRange((weights.frames - 1) * 96, weights.frames * 96)

    /** The score of the newest window, or 0 while there is not enough sound yet to have one. */
    fun feed(chunk: ShortArray): Float {
        require(chunk.size == 1280)
        System.arraycopy(history, 1280, history, 0, 480)
        System.arraycopy(chunk, 0, history, 480, 1280)
        blocks++
        var sum = 0.0
        for (s in chunk) sum += s.toDouble() * s
        val rms = sqrt(sum / 1280)
        levels[(blocks % FLOOR_BLOCKS).toInt()] = rms
        // A negative [quiet] computes always (the tests compare with the Python that way).
        if (quiet < 0 || rms > max(quiet, floor() * ABOVE_FLOOR)) loudAt = blocks
        // The first block has nothing before it: it only fills the history.
        if (blocks < 2) return 0f
        for (f in mel.frames(history)) embedder.putMel(next++, f)
        val newest = (next - 76) / 8
        val oldest = newest - weights.frames + 1
        // The oldest window needs mel frames from 8 × oldest on (the first frame is number 4).
        if (oldest < 1) return 0f
        // Nothing near a voice in the last 1.3 s: no word can be in the window.
        if (blocks - loudAt > weights.frames + 1) return 0f
        for (k in 0 until weights.frames) {
            val e = embedder.embedding(oldest + k)
            System.arraycopy(e, 0, input, k * 96, 96)
        }
        computed++
        return classifier.score(input)
    }

    /** The room's own level: the quietest tenth of the last 10 s (a voice has gaps; a steady noise doesn't). */
    private fun floor(): Double {
        val n = minOf(blocks, FLOOR_BLOCKS.toLong()).toInt()
        if (n < FLOOR_BLOCKS) return 0.0
        System.arraycopy(levels, 0, sorted, 0, n)
        java.util.Arrays.sort(sorted, 0, n)
        return sorted[n / 10]
    }

    companion object {
        /** RMS (of 32768) below which a block is quiet: ~ −62 dBFS, far under any voice at arm's length. */
        const val QUIET = 26.0
        /** ~8 dB over the room's level: something new (a voice) — a steady noise never is. */
        const val ABOVE_FLOOR = 2.5
        /** 10 s of blocks. */
        const val FLOOR_BLOCKS = 125
    }
}
