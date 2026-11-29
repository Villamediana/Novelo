"""Reference of what the phone computes (the Kotlin port mirrors this, op by op):

 - mel frames: periodic Hann(400) centered in 512, rfft, power, 32 mel bands, 10*log10 (floor 1e-10),
   clipped at (block max - 80 dB) per 1280-sample block (as openWakeWord's streaming does), then x/10 + 2;
 - Google's speech embedding, evaluated lazily layer by layer with absolute frame indices, so each new
   80 ms computes only the new columns (a window starting at mel frame 8k gives final frame k);
 - export of the weights to one binary asset (`wake.bin`), read by the app.

Run: oww_ref.py check   (compares with onnxruntime, streaming and whole-window)
     oww_ref.py export <classifier.npz> <out.bin>
"""
import sys, struct
import numpy as np
import onnx
from onnx import numpy_helper

D = '/root/wake-lab/venv/lib/python3.12/site-packages/openwakeword/resources/models/'


def load_mel():
    m = onnx.load(D + 'melspectrogram.onnx')
    w = {t.name: numpy_helper.to_array(t) for t in m.graph.initializer}
    return w['0.stft.conv_real.weight'][0, 0, :].astype(np.float32), w['1.melW'].astype(np.float32)


def load_embedding():
    """The network as a list of layers: ('conv', W[o,c,kt,kf], b[o], padF, act) / ('pool', pt, pf)."""
    m = onnx.load(D + 'embedding_model.onnx')
    init = {t.name: numpy_helper.to_array(t) for t in m.graph.initializer}
    layers = []
    for n in m.graph.node:
        if n.op_type == 'Conv':
            W = init[n.input[1]].astype(np.float32)
            b = init[n.input[2]].astype(np.float32) if len(n.input) > 2 else np.zeros(W.shape[0], np.float32)
            pads = next((list(a.ints) for a in n.attribute if a.name == 'pads'), [0, 0, 0, 0])
            layers.append({'op': 'conv', 'W': W, 'b': b, 'padF': pads[1], 'post': []})
        elif n.op_type == 'MaxPool':
            k = next(list(a.ints) for a in n.attribute if a.name == 'kernel_shape')
            layers.append({'op': 'pool', 'pt': k[0], 'pf': k[1]})
        elif n.op_type == 'Relu':
            layers[-1]['post'].append(('relu',))
        elif n.op_type == 'BatchNormalization':
            scale, B, mean, var = (init[i].astype(np.float64) for i in n.input[1:5])
            eps = next(a.f for a in n.attribute if a.name == 'epsilon')
            a = scale / np.sqrt(var + eps)
            layers[-1]['post'].append(('affine', a.astype(np.float32), (B - mean * a).astype(np.float32)))
        elif n.op_type == 'LeakyRelu':
            alpha = next(a.f for a in n.attribute if a.name == 'alpha')
            layers[-1]['post'].append(('leaky', alpha))
        elif n.op_type == 'Max':
            c = next(init[i] for i in n.input if i in init)
            layers[-1]['post'].append(('floor', float(c.ravel()[0])))
    return layers


class Mel:
    """Streaming mel frames, 8 per 1280 samples, the way openWakeWord's streaming makes them."""

    def __init__(self):
        self.win, self.melW = load_mel()
        self.buf = np.zeros(0, np.float32)

    def block(self, x):
        frames = np.stack([x[i * 160:i * 160 + 512] for i in range((len(x) - 512) // 160 + 1)])
        F = np.fft.rfft(frames.astype(np.float64) * self.win, axis=1)
        p = (F.real ** 2 + F.imag ** 2) @ self.melW.astype(np.float64)
        db = 10 * np.log10(np.maximum(p, 1e-10))
        db = np.maximum(db, db.max() - 80)
        return (db / 10 + 2).astype(np.float32)


class Embedder:
    """The embedding network evaluated lazily: frames[layer][t] cached by absolute time index."""

    def __init__(self, layers, keep=160):
        self.layers = layers
        self.keep = keep
        self.cache = [dict() for _ in range(len(layers) + 1)]  # level 0 = mel frames (padded to 34)

    def put_mel(self, t, frame32):
        f = np.zeros(34, np.float32)
        f[1:33] = frame32
        self.cache[0][t] = f[None, :]  # [C=1, F=34]
        for c in self.cache:
            if len(c) > self.keep:
                for k in sorted(c)[: len(c) - self.keep]:
                    del c[k]

    def frame(self, level, t):
        c = self.cache[level]
        if t in c:
            return c[t]
        L = self.layers[level - 1]
        if L['op'] == 'pool':
            ins = [self.frame(level - 1, L['pt'] * t + i) for i in range(L['pt'])]
            x = np.max(np.stack(ins), axis=0)  # over time
            C, F = x.shape
            x = x[:, : (F // L['pf']) * L['pf']].reshape(C, F // L['pf'], L['pf']).max(axis=2)
        else:
            W, b = L['W'], L['b']
            o, ci, kt, kf = W.shape
            ins = [self.frame(level - 1, t + i) for i in range(kt)]
            Fin = ins[0].shape[1]
            p = L['padF']
            Fout = Fin + 2 * p - kf + 1
            x = np.repeat(b[:, None], Fout, axis=1).astype(np.float32)
            for i in range(kt):
                xi = np.pad(ins[i], ((0, 0), (p, p))) if p else ins[i]
                for j in range(kf):
                    x += np.einsum('oc,cf->of', W[:, :, i, j], xi[:, j:j + Fout])
            for post in L['post']:
                if post[0] == 'relu':
                    x = np.maximum(x, 0)
                elif post[0] == 'affine':
                    x = x * post[1][:, None] + post[2][:, None]
                elif post[0] == 'leaky':
                    x = np.where(x > 0, x, x * post[1])
                elif post[0] == 'floor':
                    x = np.maximum(x, post[1])
        c[t] = x.astype(np.float32)
        return c[t]

    def embedding(self, k):
        """The embedding of the window starting at mel frame 8k."""
        return self.frame(len(self.layers), k).reshape(-1)


def stream(x16, mel=None, emb=None):
    """Embeddings of int16 audio fed 1280 samples at a time, from a fresh start (76 frames of ones first)."""
    mel = mel or Mel()
    emb = emb or Embedder(load_embedding())
    t = 0
    for i in range(76):
        emb.put_mel(t, np.ones(32, np.float32)); t += 1
    raw = np.zeros(0, np.float32)
    out = []
    for i in range(0, len(x16) - 1279, 1280):
        raw = np.concatenate([raw, x16[i:i + 1280].astype(np.float32)])[-(1280 + 480):]
        if len(raw) < 1760:
            continue
        for f in mel.block(raw):
            emb.put_mel(t, f); t += 1
        out.append(emb.embedding((t - 76) // 8))
    return np.array(out)


def check():
    import onnxruntime as ort
    from openwakeword.utils import AudioFeatures
    rng = np.random.default_rng(1)
    import soundfile as sf
    x, sr = sf.read('/root/wake-lab/data/probe/cmd1.wav', dtype='int16')
    x = np.concatenate([np.zeros(8000, np.int16), x, (rng.standard_normal(16000) * 200).astype(np.int16)])
    ours = stream(x)
    af = AudioFeatures()
    # openWakeWord's own streaming, the same chunks.
    ref = []
    for i in range(0, len(x) - 1279, 1280):
        af(x[i:i + 1280])
        ref.append(af.get_features(1)[0, -1])
    ref = np.array(ref)
    n = min(len(ours), len(ref))
    # Its first windows include its buffer's warm-up (zeros of 10 s): compare once ours is warm too.
    d = np.abs(ours[10:n] - ref[10:n]).max()
    print('streaming embeddings: frames', n, 'max abs diff vs openWakeWord', d, 'scale', np.abs(ref).max())
    # Whole window through onnxruntime vs our lazy network on one window of real mel frames.
    mel = Mel()
    melframes = mel.block(x[:12160 + 352].astype(np.float32))
    sess = ort.InferenceSession(D + 'embedding_model.onnx')
    w = melframes[:76][None, :, :, None]
    r = sess.run(None, {'input_1': w})[0].squeeze()
    e = Embedder(load_embedding())
    for t in range(76):
        e.put_mel(t, melframes[t])
    print('one window: max abs diff vs onnxruntime', np.abs(e.embedding(0) - r).max())


def export(classifier_npz, out):
    """wake.bin: 'NWAK' v1 · window[512] · mel[257*32] · layers · classifier (dense layers, each with an op)."""
    win, melW = load_mel()
    layers = load_embedding()
    clf = np.load(classifier_npz)
    b = bytearray(b'NWAK') + struct.pack('<i', 1)
    f32 = lambda a: np.asarray(a, '<f4').tobytes()
    b += f32(win) + f32(melW)
    b += struct.pack('<i', len(layers))
    for L in layers:
        if L['op'] == 'pool':
            b += struct.pack('<iii', 2, L['pt'], L['pf'])
            continue
        o, c, kt, kf = L['W'].shape
        relu = any(p[0] == 'relu' for p in L['post'])
        aff = next((p for p in L['post'] if p[0] == 'affine'), None)
        leaky = next((p[1] for p in L['post'] if p[0] == 'leaky'), 0.0)
        floor = next((p[1] for p in L['post'] if p[0] == 'floor'), None)
        flags = (1 if relu else 0) | (2 if aff is not None else 0) | (4 if leaky else 0) | (8 if floor is not None else 0)
        b += struct.pack('<iiiiiii', 1, o, c, kt, kf, L['padF'], flags) + struct.pack('<ff', leaky, floor if floor is not None else 0.0)
        b += f32(L['W']) + f32(L['b'])
        if aff is not None:
            b += f32(aff[1]) + f32(aff[2])
    # The classifier: its own small list (see train.py), 16 frames × 96 in, one score out.
    names = sorted(k for k in clf.files if k.startswith('op'))
    b += struct.pack('<ii', int(clf['frames']), len(names))
    for k in names:
        kind = str(clf[k])
        i = k[2:]
        if kind == 'dense':
            W = clf['W' + i]; bias = clf['b' + i]
            b += struct.pack('<iii', 1, W.shape[1], W.shape[0]) + f32(W) + f32(bias)  # W stored [out, in]
        elif kind == 'layernorm':
            g = clf['g' + i]; be = clf['be' + i]
            b += struct.pack('<ii', 2, len(g)) + struct.pack('<f', float(clf['eps' + i])) + f32(g) + f32(be)
        elif kind == 'relu':
            b += struct.pack('<i', 3)
        elif kind == 'sigmoid':
            b += struct.pack('<i', 4)
    open(out, 'wb').write(bytes(b))
    print('wrote', out, len(b), 'bytes')


if __name__ == '__main__':
    if sys.argv[1] == 'check':
        check()
    else:
        export(sys.argv[2], sys.argv[3])
