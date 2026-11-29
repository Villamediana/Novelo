"""The app's silence gate (WakeOnnx: 25 blocks under RMS 26 → asleep; the first louder block wakes it from the warm
state) on quiet "Novelo" clips after 3 s of a quiet room: scores with and without it."""
import numpy as np
from livekit.wakeword import WakeWordModel
import sys; sys.path.insert(0, '/root/wake-lab/tools')
from features import colored
rng = np.random.default_rng(4)
clips = np.load('/root/wake-lab/data/gen/pos_test_rt.npz', allow_pickle=True)['clips']
M = '/root/lk-lab/novelo_1500.onnx'

def run(x16, gate, quiet=26.0):
    m = WakeWordModel(models=[M]); name = m.model_names[0]
    qb, asleep, best = 0, False, 0.0
    for i in range(0, len(x16) - 1279, 1280):
        b = x16[i:i + 1280]
        if gate:
            q = np.sqrt(np.mean(b.astype(np.float64) ** 2)) < quiet
            qb = qb + 1 if q else 0
            if qb > 25: asleep = True; continue
            if asleep: asleep = False; m = WakeWordModel(models=[M])
        best = max(best, m.predict(b)[name])
    return best

for peak in (-50, -45, -40, -35, -30):
    a, b, c = [], [], []
    for clip in clips:
        x = clip.astype(np.float32) / 32767
        x = x / (np.abs(x).max() + 1e-9) * 10 ** (peak / 20)
        x = np.concatenate([np.zeros(48000), x, np.zeros(16000)]).astype(np.float32)
        x += colored(len(x), rng) * 10 ** (-72 / 20)
        x16 = np.clip(x * 32767, -32768, 32767).astype(np.int16)
        a.append(run(x16, False)); b.append(run(x16, True)); c.append(run(x16, True, quiet=8.0))
    a, b, c = map(np.array, (a, b, c))
    print(f'peak {peak}: no gate ≥0.7 {np.mean(a>=0.7):.2f} ≥0.5 {np.mean(a>=0.5):.2f} | gate 26 ≥0.7 {np.mean(b>=0.7):.2f} ≥0.5 {np.mean(b>=0.5):.2f} | gate 8 ≥0.7 {np.mean(c>=0.7):.2f} ≥0.5 {np.mean(c>=0.5):.2f}', flush=True)
