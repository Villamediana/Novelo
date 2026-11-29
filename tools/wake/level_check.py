"""The detector against how loud the voice comes in: held-out natural "Novelo" clips at peak levels a phone's
VOICE_RECOGNITION microphone gives (no automatic gain: quiet), with a phone-like noise floor; raw, and through a
simple gain that brings the recent peak to a target (what the app could do before the model)."""
import numpy as np, json
from livekit.wakeword import WakeWordModel
import sys; sys.path.insert(0, '/root/wake-lab/tools')
from features import colored
rng = np.random.default_rng(4)
d = np.load('/root/wake-lab/data/gen/pos_test_rt.npz', allow_pickle=True)
clips = d['clips']

def scores(x16):
    m = WakeWordModel(models=['/root/lk-lab/novelo_1500.onnx']); name = m.model_names[0]
    return np.array([m.predict(x16[i:i + 1280])[name] for i in range(0, len(x16) - 1279, 1280)])

def agc(x, target=-12.0, max_gain_db=30.0, floor=40.0):
    """Per 80 ms block: the gain that brings the loudest block of the last ~1.5 s to [target] dBFS peak, at most
    [max_gain_db], never above 1 for blocks of pure room (peak under [floor])."""
    out = np.zeros_like(x, dtype=np.float32); peaks = []; g = 1.0
    for i in range(0, len(x) - 1279, 1280):
        b = x[i:i + 1280].astype(np.float32)
        peaks.append(np.abs(b).max()); peaks[:] = peaks[-19:]
        p = max(peaks)
        want = min(10 ** (max_gain_db / 20), (32767 * 10 ** (target / 20)) / max(p, 1.0)) if p > floor else g
        g = want if want < g else g * 0.7 + want * 0.3  # down at once, up gently
        out[i:i + 1280] = b * g
    return np.clip(out, -32768, 32767).astype(np.int16)

res = {}
for peak in (-50, -45, -40, -35, -30, -20, -10):
    raw, gained = [], []
    for c in clips:
        c = c.astype(np.float32) / 32767
        c = c / (np.abs(c).max() + 1e-9) * 10 ** (peak / 20)
        x = np.concatenate([np.zeros(16000), c, np.zeros(16000)]).astype(np.float32)
        x += colored(len(x), rng) * 10 ** (-72 / 20)
        x16 = np.clip(x * 32767, -32768, 32767).astype(np.int16)
        raw.append(float(scores(x16).max())); gained.append(float(scores(agc(x16)).max()))
    raw, gained = np.array(raw), np.array(gained)
    print(f'peak {peak:>4} dBFS: raw median {np.median(raw):.2f} ≥0.5 {np.mean(raw>=0.5):.2f} ≥0.7 {np.mean(raw>=0.7):.2f} | with gain median {np.median(gained):.2f} ≥0.5 {np.mean(gained>=0.5):.2f} ≥0.7 {np.mean(gained>=0.7):.2f}', flush=True)
