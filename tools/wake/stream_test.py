"""The phone's day, simulated: held-out voices saying "Novelo" inside one long stream — with speech, TV-like
babble and noise around, near and far — run through the phone's streaming features. Counts what fires within
a moment after each word (recall, delay) and what fires anywhere else (false alarms), for thresholds and for
1 or 2 windows in a row.

  stream_test.py <classifier.npz> <pos_test.npz> <minutes_of_background> <seed> [--neg <neg_test.npz>]
"""
import sys, io
import numpy as np
sys.path.insert(0, '/root/wake-lab/tools')
from features import mel_stream, embed_windows, load_speech, load_rirs, colored
from fixture import classify
from scipy.signal import fftconvolve

clf = np.load(sys.argv[1])
pos = np.load(sys.argv[2], allow_pickle=True)
minutes = float(sys.argv[3])
rng = np.random.default_rng(int(sys.argv[4]))
neg = np.load(sys.argv[sys.argv.index('--neg') + 1], allow_pickle=True) if '--neg' in sys.argv else None

speech = load_speech('/root/wake-lab/data/mlsfull/pt_dev.parquet', minutes, rng)
bg = np.concatenate(speech)
rirs = load_rirs(True)
n = len(bg)
x = np.zeros(n, np.float32)
# Background: the speech itself at a varying level (someone talking, a TV), and noise.
level = np.repeat(10 ** (rng.uniform(-40, -18, n // 16000 + 1) / 20), 16000)[:n]
x += bg / (np.abs(bg).max() + 1e-9) * level
x += colored(n, rng) * 10 ** (-55 / 20)
# The words: every ~6 s, a held-out voice says "Novelo" (sometimes far: a room's echo, quieter).
ends, kinds = [], []
t = 32000
clips, cends = pos['clips'], pos['ends']
order = rng.permutation(len(clips))
k = 0
while t < n - 48000 and k < len(order):
    c = clips[order[k]].astype(np.float32) / 32767
    e = int(cends[order[k]])
    k += 1
    if rng.random() < 0.4:
        c = fftconvolve(c, rirs[rng.integers(len(rirs))])[:len(c)]
    lvl = 10 ** (rng.uniform(-26, -6) / 20)
    c = c / (np.abs(c).max() + 1e-9) * lvl
    x[t:t + len(c)] += c[: n - t]
    ends.append(t + e)
    t += len(c) + int(rng.uniform(4, 8) * 16000)
negs = []
if neg is not None:
    # Look-alike words from held-out voices, between the "Novelo"s: these must not fire.
    for i in range(min(len(neg['clips']), len(ends))):
        c = neg['clips'][i].astype(np.float32) / 32767
        at = ends[i] + int(rng.uniform(1.8, 3.0) * 16000)
        if at + len(c) >= n:
            break
        x[at:at + len(c)] += c / (np.abs(c).max() + 1e-9) * 10 ** (rng.uniform(-26, -6) / 20)
        negs.append((at, at + len(c)))
x16 = np.clip(x * 32767, -32768, 32767).astype(np.int16)
mel = mel_stream(x16)
e = embed_windows(mel)
s = np.array([classify(clf, e[i - 16:i]) for i in range(16, len(e) + 1)])
# Each window ends where its newest mel frame ends (frame j covers samples 800 + 160 j … + 512).
starts = np.arange(len(e)) * 8 + (len(mel) - 76 - (len(e) - 1) * 8)
win_end = (800 + 160 * (starts[np.arange(16, len(e) + 1) - 1] + 75) + 512).astype(np.int64)
hours = n / 16000 / 3600
print(f'stream: {n / 16000 / 60:.1f} min, {len(ends)} "Novelo", {len(negs)} look-alikes')
for patience in (1, 2):
    for thr in (0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9):
        above = s >= thr
        if patience == 2:
            above = above & np.concatenate([[False], above[:-1]])
        fire = np.where(above)[0]
        # One activation per run, then 2 s of rest.
        acts, last = [], -10 ** 9
        for i in fire:
            if win_end[i] - last >= 32000:
                acts.append(win_end[i]); last = win_end[i]
        acts = np.array(acts)
        hit, delays, used = 0, [], set()
        for we in ends:
            m = np.where((acts >= we - 4000) & (acts <= we + 16000))[0]
            if len(m):
                hit += 1; delays.append((acts[m[0]] - we) / 16000); used.add(m[0])
        fa = len(acts) - len(used)
        neg_hits = sum(1 for a, b in negs if np.any((acts >= a) & (acts <= b + 8000)))
        print(f'patience {patience} thr {thr:.1f}: recall {hit / len(ends):.3f}  delay {np.median(delays) if delays else 0:.2f}s  '
              f'false alarms {fa} ({fa / hours:.2f}/h)  look-alikes fired {neg_hits}/{len(negs)}')
