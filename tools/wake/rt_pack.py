"""The gpt-realtime voices (data/rt/<voice>-<p|n>NN.pcm, 24 kHz) as gen.py's sets: trimmed, 16 kHz, word at the end."""
import glob, numpy as np
from scipy.signal import resample_poly
TEST = {'cedar', 'shimmer'}
sets = {}
for f in sorted(glob.glob('/root/wake-lab/data/rt/*.pcm')):
    name = f.split('/')[-1][:-4]
    voice, tag = name.rsplit('-', 1)
    x = np.frombuffer(open(f, 'rb').read(), '<i2').astype(np.float32) / 32767
    if len(x) < 2400: continue
    y = resample_poly(x, 2, 3)
    a = np.abs(y); thr = max(a.max() * 0.04, 0.003)
    idx = np.where(a > thr)[0]
    if not len(idx): continue
    y = y[max(0, idx[0] - 800): idx[-1] + 480]
    kind = 'pos' if tag[0] == 'p' else 'neg'
    split = 'test' if voice in TEST else 'train'
    sets.setdefault((kind, split), []).append((y, voice))
for (kind, split), items in sets.items():
    clips = [(np.clip(y / (np.abs(y).max() + 1e-9) * 0.7, -1, 1) * 32767).astype(np.int16) for y, _ in items]
    d = [len(c) / 16000 for c in clips]
    np.savez(f'/root/wake-lab/data/gen/{kind}_{split}_rt.npz', clips=np.array(clips, dtype=object), ends=np.array([len(c) for c in clips]), meta=np.array([v for _, v in items]))
    print(kind, split, len(clips), f'duration {np.min(d):.2f}-{np.max(d):.2f} s, median {np.median(d):.2f}')
