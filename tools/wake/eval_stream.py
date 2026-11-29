"""A livekit-wakeword ONNX model on the same simulated day as tools/wake/stream_test.py (held-out natural voices
saying "Novelo" amid Portuguese speech and noise, look-alikes in between), plus false alarms on long held-out
Portuguese speech alone. Usage: eval_stream.py <model.onnx> [minutes] [seed]"""
import sys
import numpy as np
sys.path.insert(0, '/root/wake-lab/tools')
from features import load_speech, load_rirs, colored
from scipy.signal import fftconvolve
from livekit.wakeword import WakeWordModel

model_path = sys.argv[1]
minutes = float(sys.argv[2]) if len(sys.argv) > 2 else 25
rng = np.random.default_rng(int(sys.argv[3]) if len(sys.argv) > 3 else 5)


def scores(x16):
    m = WakeWordModel(models=[model_path])
    name = m.model_names[0]
    out = []
    for i in range(0, len(x16) - 1279, 1280):
        out.append(m.predict(x16[i:i + 1280])[name])
    return np.array(out)


def acts(s, thr, patience=1):
    above = s >= thr
    if patience == 2:
        above = above & np.concatenate([[False], above[:-1]])
    out, last = [], -10 ** 9
    for i in np.where(above)[0]:
        end = (i + 1) * 1280
        if end - last >= 32000:
            out.append(end); last = end
    return np.array(out)


def day(pos_npz, neg_npz):
    speech = load_speech('/root/wake-lab/data/mlsfull/pt_dev.parquet', minutes, rng)
    bg = np.concatenate(speech)
    rirs = load_rirs(True)
    n = len(bg)
    x = np.zeros(n, np.float32)
    level = np.repeat(10 ** (rng.uniform(-40, -18, n // 16000 + 1) / 20), 16000)[:n]
    x += bg / (np.abs(bg).max() + 1e-9) * level
    x += colored(n, rng) * 10 ** (-55 / 20)
    pos = np.load(pos_npz, allow_pickle=True); neg = np.load(neg_npz, allow_pickle=True)
    ends, negs, t, k = [], [], 32000, 0
    order = rng.permutation(len(pos['clips']))
    while t < n - 48000 and k < len(order):
        c = pos['clips'][order[k]].astype(np.float32) / 32767; e = int(pos['ends'][order[k]]); k += 1
        if rng.random() < 0.4:
            c = fftconvolve(c, rirs[rng.integers(len(rirs))])[:len(c)]
        c = c / (np.abs(c).max() + 1e-9) * 10 ** (rng.uniform(-26, -6) / 20)
        x[t:t + len(c)] += c[: n - t]
        ends.append(t + e)
        t += len(c) + int(rng.uniform(4, 8) * 16000)
    for i in range(min(len(neg['clips']), len(ends))):
        c = neg['clips'][i].astype(np.float32) / 32767
        at = ends[i] + int(rng.uniform(1.8, 3.0) * 16000)
        if at + len(c) >= n: break
        x[at:at + len(c)] += c / (np.abs(c).max() + 1e-9) * 10 ** (rng.uniform(-26, -6) / 20)
        negs.append((at, at + len(c)))
    return np.clip(x * 32767, -32768, 32767).astype(np.int16), ends, negs, n / 16000 / 3600


for tag, (p, q) in {'natural': ('pos_test_rt', 'neg_test_rt'), 'piper': ('pos_test_31', 'neg_test_41')}.items():
    x16, ends, negs, hours = day(f'/root/wake-lab/data/gen/{p}.npz', f'/root/wake-lab/data/gen/{q}.npz')
    s = scores(x16)
    print(f'== {tag}: {len(ends)} "Novelo", {len(negs)} look-alikes, {hours * 60:.0f} min', flush=True)
    for patience in (1, 2):
        for thr in (0.3, 0.5, 0.7, 0.9):
            a = acts(s, thr, patience)
            hit, used = 0, set()
            for we in ends:
                m = np.where((a >= we - 8000) & (a <= we + 16000))[0]
                if len(m): hit += 1; used.add(m[0])
            neg_hits = sum(1 for lo, hi in negs if np.any((a >= lo) & (a <= hi + 8000)))
            other = len(a) - len(used) - neg_hits
            print(f'  patience {patience} thr {thr}: recall {hit / len(ends):.3f}  look-alikes fired {neg_hits}/{len(negs)}  other false alarms {other / hours:.1f}/h', flush=True)
# Long held-out speech alone (other readers): what fires on a day of talk.
speech = load_speech('/root/wake-lab/data/mlsfull/pt_test.parquet', minutes * 2, rng)
x = np.concatenate(speech); x16 = (x / (np.abs(x).max() + 1e-9) * 0.5 * 32767).astype(np.int16)
s = scores(x16)
h = len(x16) / 16000 / 3600
print(f'== speech only: {h * 60:.0f} min ' + '  '.join(f'thr {t}: {len(acts(s, t)) / h:.1f}/h' for t in (0.3, 0.5, 0.7, 0.9)), flush=True)
