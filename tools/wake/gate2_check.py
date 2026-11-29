"""A gate that follows the room: quiet = under twice its noise floor (and under 26); waking, the model is fed the
last 4 blocks it skipped. Scores on quiet clips after a quiet room, and how much the model runs in rooms."""
import numpy as np
from livekit.wakeword import WakeWordModel
import sys; sys.path.insert(0, '/root/wake-lab/tools')
from features import colored
rng = np.random.default_rng(4)
clips = np.load('/root/wake-lab/data/gen/pos_test_rt.npz', allow_pickle=True)['clips']
M = '/root/lk-lab/novelo_1500.onnx'

class Gate:
    def __init__(self): self.m = WakeWordModel(models=[M]); self.name = self.m.model_names[0]; self.qb = 0; self.asleep = False; self.noise = 30.0; self.back = []; self.ran = 0
    def feed(self, b):
        r = float(np.sqrt(np.mean(b.astype(np.float64) ** 2)))
        self.noise = self.noise * 0.9 + r * 0.1 if r < self.noise else self.noise * 0.995 + r * 0.005
        quiet = r < min(26.0, max(4.0, self.noise * 2.0))
        self.qb = self.qb + 1 if quiet else 0
        if self.qb > 25:
            self.asleep = True; self.back = (self.back + [b])[-4:]; return 0.0
        if self.asleep:
            self.asleep = False; self.m = WakeWordModel(models=[M])
            for p in self.back: self.m.predict(p); self.ran += 1
            self.back = []
        self.ran += 1
        return self.m.predict(b)[self.name]

for peak in (-55, -50, -45, -40, -30):
    a = []
    for clip in clips:
        x = clip.astype(np.float32) / 32767
        x = x / (np.abs(x).max() + 1e-9) * 10 ** (peak / 20)
        x = np.concatenate([np.zeros(48000), x, np.zeros(16000)]).astype(np.float32)
        x += colored(len(x), rng) * 10 ** (-72 / 20)
        x16 = np.clip(x * 32767, -32768, 32767).astype(np.int16)
        g = Gate(); a.append(max(g.feed(x16[i:i + 1280]) for i in range(0, len(x16) - 1279, 1280)))
    a = np.array(a)
    print(f'peak {peak}: new gate ≥0.7 {np.mean(a>=0.7):.2f} ≥0.6 {np.mean(a>=0.6):.2f} ≥0.5 {np.mean(a>=0.5):.2f}', flush=True)
for floor in (-80, -72, -65, -58):
    x = colored(16000 * 60, rng) * 10 ** (floor / 20)
    x16 = np.clip(x * 32767, -32768, 32767).astype(np.int16)
    g = Gate()
    for i in range(0, len(x16) - 1279, 1280): g.feed(x16[i:i + 1280])
    print(f'a minute of room at {floor} dBFS: the model ran {g.ran} of {len(x16)//1280} blocks', flush=True)
