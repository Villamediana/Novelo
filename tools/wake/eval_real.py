"""Real people: the score over recordings where someone says "novelo" (or "novela") inside a sentence (MLS
audiobooks), as the phone would compute it (features.py's streaming), and over the clips of any folder.

  eval_real.py <classifier.npz> <dir or files...>
"""
import sys, glob, json
import numpy as np
import soundfile as sf
from scipy.signal import resample_poly
sys.path.insert(0, '/root/wake-lab/tools')
from features import mel_stream, embed_windows
from fixture import classify


def scores_of(clf, x16):
    e = embed_windows(mel_stream(np.concatenate([np.zeros(16000, np.int16), x16])))
    if len(e) < 16:
        return np.zeros(0)
    return np.array([classify(clf, e[i - 16:i]) for i in range(16, len(e) + 1)])


def load(f):
    x, sr = sf.read(f, dtype='float32', always_2d=True)
    x = x.mean(axis=1)
    if sr != 16000:
        g = np.gcd(sr, 16000); x = resample_poly(x, 16000 // g, sr // g)
    return (np.clip(x, -1, 1) * 32767).astype(np.int16)


if __name__ == '__main__':
    clf = np.load(sys.argv[1])
    files = []
    for a in sys.argv[2:]:
        files += sorted(glob.glob(a + '/*.opus') + glob.glob(a + '/*.wav')) if not a.endswith(('.wav', '.opus')) else [a]
    for f in files:
        s = scores_of(clf, load(f))
        top = int(np.argmax(s)) if len(s) else -1
        print(f'{f.split("/")[-1]:40s} max {s.max() if len(s) else 0:.3f} at {top * 0.08:.2f}s  windows>0.5: {int((s >= 0.5).sum())}')
