"""Features exactly as the phone makes them, for training and evaluation.

Mel frames come in 80 ms blocks (1280 new samples + 480 before), each block clipped at its own max - 80 dB,
x/10 + 2; embeddings every 8 frames over 76; the classifier sees the last 16 embeddings. A training clip is
CLIP samples long and yields exactly 16 embeddings aligned at its end (the newest window last).

  features.py clips <in.npz> <out.npy> <pos|neg> <copies> <seed> [--test]   augmented clips → (N,16,96)
  features.py speech <parquet> <out.npy> <max_minutes> <seed>                long speech → all windows (N,16,96)
"""
import sys, glob, io, os
import numpy as np
import onnxruntime as ort
import soundfile as sf
from scipy.signal import fftconvolve, lfilter, butter, resample_poly

D = '/root/wake-lab/venv/lib/python3.12/site-packages/openwakeword/resources/models/'
BLOCK, HIST = 1280, 480
CLIP = 1280 * 26  # 2.08 s → 200 mel frames → 16 embeddings at the end
_mel = None
_emb = None


def models():
    global _mel, _emb
    if _mel is None:
        import onnx
        from onnx import numpy_helper
        m = onnx.load(D + 'melspectrogram.onnx')
        w = {t.name: numpy_helper.to_array(t) for t in m.graph.initializer}
        _mel = (w['0.stft.conv_real.weight'][0, 0, :].astype(np.float64), w['1.melW'].astype(np.float64))
        so = ort.SessionOptions()
        so.intra_op_num_threads = int(os.environ.get('THREADS', '2'))
        _emb = ort.InferenceSession(D + 'embedding_model.onnx', so)
    return _mel, _emb


def mel_stream(x):
    """All mel frames of int16 audio x as the phone makes them, block by block (from sample 0)."""
    (win, melW), _ = models()
    x = x.astype(np.float64)
    nb = (len(x) - BLOCK) // BLOCK  # blocks j = 1..nb, each [1280j-480, 1280j+1280)
    if nb <= 0:
        return np.zeros((0, 32), np.float32)
    idx = np.arange(BLOCK - HIST, BLOCK - HIST + nb * BLOCK, BLOCK)  # block starts
    starts = (idx[:, None] + np.arange(8)[None, :] * 160).reshape(-1)
    frames = x[starts[:, None] + np.arange(512)[None, :]]
    F = np.fft.rfft(frames * win, axis=1)
    p = (F.real ** 2 + F.imag ** 2) @ melW
    db = 10 * np.log10(np.maximum(p, 1e-10)).reshape(nb, 8, 32)
    db = np.maximum(db, db.max(axis=(1, 2), keepdims=True) - 80)
    return (db.reshape(-1, 32) / 10 + 2).astype(np.float32)


def embed_windows(mel):
    """Embeddings of every window of 76 frames stepping by 8 (the newest last)."""
    _, emb = models()
    n = (len(mel) - 76) // 8 + 1
    if n <= 0:
        return np.zeros((0, 96), np.float32)
    starts = np.arange(n) * 8 + (len(mel) - 76 - (n - 1) * 8)
    out = []
    for i in range(0, n, 128):
        batch = np.stack([mel[s:s + 76] for s in starts[i:i + 128]])[:, :, :, None]
        out.append(emb.run(None, {'input_1': batch})[0].reshape(-1, 96))
    return np.concatenate(out)


def clip_features(clips):
    """(N, CLIP) int16 → (N, 16, 96)."""
    out = np.zeros((len(clips), 16, 96), np.float32)
    mels = [mel_stream(c) for c in clips]
    # Batch all windows of all clips through the network at once.
    allw = []
    for m in mels:
        n = (len(m) - 76) // 8 + 1
        s = len(m) - 76 - (n - 1) * 8
        allw += [m[s + 8 * k: s + 8 * k + 76] for k in range(n - 16, n)]
    _, emb = models()
    allw = np.stack(allw)[:, :, :, None]
    res = []
    for i in range(0, len(allw), 128):
        res.append(emb.run(None, {'input_1': allw[i:i + 128]})[0].reshape(-1, 96))
    return np.concatenate(res).reshape(len(clips), 16, 96)


# ── augmentation ───────────────────────────────────────────────────────────

def load_rirs(test):
    files = sorted(glob.glob('/root/wake-lab/data/rir/*.wav'))
    files = files[220:] if test else files[:220]
    out = []
    for f in files:
        r, sr = sf.read(f, dtype='float32')
        if r.ndim > 1: r = r[:, 0]
        if sr != 16000:
            g = np.gcd(sr, 16000); r = resample_poly(r, 16000 // g, sr // g)
        out.append(r / (np.abs(r).max() + 1e-9))
    return out


def load_speech(parquet, minutes, rng):
    import pyarrow.parquet as pq
    pf = pq.ParquetFile(parquet)
    groups = rng.permutation(pf.num_row_groups)
    out, total = [], 0.0
    rows = (r for g in groups for r in pf.read_row_group(int(g), columns=['audio', 'transcript']).to_pylist())
    for row in rows:
        if 'novelo' in row['transcript']:
            continue
        x, sr = sf.read(io.BytesIO(row['audio']['bytes']), dtype='float32')
        if x.ndim > 1: x = x.mean(axis=1)
        if sr != 16000:
            g = np.gcd(sr, 16000); x = resample_poly(x, 16000 // g, sr // g)
        out.append(x.astype(np.float32))
        total += len(x) / 16000 / 60
        if total >= minutes:
            break
    return out


def colored(n, rng):
    kind = rng.integers(3)
    w = rng.standard_normal(n)
    if kind == 1:  # pink-ish
        w = lfilter([0.049922035, -0.095993537, 0.050612699, -0.004408786], [1, -2.494956002, 2.017265875, -0.522189400], w)
    elif kind == 2:  # brown
        w = np.cumsum(w); w -= np.convolve(w, np.ones(400) / 400, mode='same')
    return (w / (np.std(w) + 1e-9)).astype(np.float32)


def augment(x, rng, rirs, speech, end, place, word=False):
    """One CLIP-long window: x (float, word ending at [end]) placed so it ends at [place], then room, noise, level.
    [word]: x is "Novelo" — it stays clearly above what is around it (6–30 dB over speech, 3–30 dB over noise): a
    "Novelo" drowned in someone else's talk teaches the model that talk is "Novelo" (the first try fired on it)."""
    out = np.zeros(CLIP, np.float32)
    start = place - end
    a, b = max(0, start), min(CLIP, start + len(x))
    if b > a:
        out[a:b] = x[a - start:b - start]
    sig = out
    if rirs and rng.random() < 0.45:
        r = rirs[rng.integers(len(rirs))]
        sig = fftconvolve(sig, r)[:CLIP].astype(np.float32)
    # Far away or in a pocket: less of the highs.
    if rng.random() < 0.2:
        bb, aa = butter(2, rng.uniform(2500, 6000) / 8000)
        sig = lfilter(bb, aa, sig).astype(np.float32)
    p_sig = np.mean(sig[a:b] ** 2) if b > a else np.mean(sig ** 2)
    if rng.random() < 0.85:
        noise = np.zeros(CLIP, np.float32)
        babble = rng.random() < (0.35 if word else 0.6)
        if speech and babble:
            s = speech[rng.integers(len(speech))]
            if len(s) > CLIP:
                k = rng.integers(len(s) - CLIP); noise += s[k:k + CLIP]
            else:
                noise[:len(s)] += s
        else:
            noise += colored(CLIP, rng)
        snr = rng.uniform(6, 30) if word and speech and babble else rng.uniform(3, 30) if word else rng.uniform(-2, 25)
        p_n = np.mean(noise ** 2) + 1e-12
        if p_sig > 0:
            sig = sig + noise * np.sqrt(p_sig / (p_n * 10 ** (snr / 10)))
    peak = np.abs(sig).max() + 1e-9
    level = 10 ** (rng.uniform(-32, -2) / 20)
    sig = sig / peak * level
    sig += rng.standard_normal(CLIP).astype(np.float32) * 10 ** (rng.uniform(-80, -60) / 20)  # the mic's own floor
    return np.clip(sig * 32767, -32768, 32767).astype(np.int16)


def main_clips(inp, out, kind, copies, seed, test):
    rng = np.random.default_rng(seed)
    d = np.load(inp, allow_pickle=True)
    clips, ends = d['clips'], d['ends']
    rirs = load_rirs(test)
    speech = load_speech('/root/wake-lab/data/mlsfull/' + ('pt_test.parquet' if test else 'pt_9h.parquet'), 25, rng)
    feats = []
    batch = []
    total = copies * len(clips)
    done = 0
    for c in range(copies):
        for x, e in zip(clips, ends):
            xf = x.astype(np.float32) / 32767
            if kind == 'pos':
                place = CLIP - int(rng.uniform(0.05, 0.42) * 16000)  # the word ends 50–420 ms before the newest frame
            else:
                place = int(rng.uniform(0.3, 1.0) * CLIP) + int(rng.uniform(0, 0.3) * 16000)
            batch.append(augment(xf, rng, rirs, speech, int(e), place, word=(kind == 'pos')))
            if len(batch) == 128:
                feats.append(clip_features(np.stack(batch)).astype(np.float16)); done += len(batch); batch = []
                print(f'{out}: {done}/{total}', flush=True)
    if batch:
        feats.append(clip_features(np.stack(batch)).astype(np.float16))
    np.save(out, np.concatenate(feats))


def main_speech(parquet, out, minutes, seed):
    """Long speech, every window (stride 80 ms): what fires on it fires on her day. Also kept per utterance."""
    rng = np.random.default_rng(seed)
    speech = load_speech(parquet, minutes, rng)
    feats, bounds = [], [0]
    for k, s in enumerate(speech):
        x = np.concatenate([np.zeros(16000, np.float32), s])
        x16 = np.clip(x * 32767 * (10 ** (rng.uniform(-20, 0) / 20)) / (np.abs(x).max() + 1e-9), -32768, 32767).astype(np.int16)
        e = embed_windows(mel_stream(x16))
        if len(e) >= 16:
            w = np.lib.stride_tricks.sliding_window_view(e, (16, 96))[:, 0]
            feats.append(w.astype(np.float16)); bounds.append(bounds[-1] + len(w))
        if k % 50 == 0:
            print(f'{out}: {k}/{len(speech)}', flush=True)
    np.save(out, np.concatenate(feats))
    np.save(out.replace('.npy', '_bounds.npy'), np.array(bounds))
    print('hours', sum(len(s) for s in speech) / 16000 / 3600)


if __name__ == '__main__':
    if sys.argv[1] == 'clips':
        main_clips(sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5]), int(sys.argv[6]), '--test' in sys.argv)
    elif sys.argv[1] == 'speech':
        main_speech(sys.argv[2], sys.argv[3], float(sys.argv[4]), int(sys.argv[5]))
