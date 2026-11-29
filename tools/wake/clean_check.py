""""Novelo" said to the phone in a quiet-ish room: each held-out clip alone (1 s of room noise before, 1.5 s after,
a little reverb sometimes), through the app's chain — detector at a low line, then the second ear on the window
from 1.8 s before the fire to [post] after. Also look-alikes the same way. Usage: clean_check.py"""
import json, numpy as np
from vosk import Model, KaldiRecognizer, SetLogLevel
from livekit.wakeword import WakeWordModel
import sys; sys.path.insert(0, '/root/wake-lab/tools')
from features import load_rirs, colored
from scipy.signal import fftconvolve
SetLogLevel(-1)
rng = np.random.default_rng(3)
rirs = load_rirs(True)
vm = Model('/root/Novelo/app/src/main/assets/wake/ear')
rec = KaldiRecognizer(vm, 16000, json.dumps(["novelo", "novela", "novelas", "modelo", "cabelo", "nobel", "[unk]"])); rec.SetWords(True)

def ear(w):
    rec.Reset(); rec.AcceptWaveform(w.tobytes())
    return max([x['conf'] for x in json.loads(rec.FinalResult()).get('result', []) if x['word'] == 'novelo'], default=0.0)

def scene(c):
    c = c.astype(np.float32) / 32767
    if rng.random() < 0.4: c = fftconvolve(c, rirs[rng.integers(len(rirs))])[:len(c)]
    c = c / (np.abs(c).max() + 1e-9) * 10 ** (rng.uniform(-20, -6) / 20)
    x = np.concatenate([np.zeros(16000), c, np.zeros(24000)]).astype(np.float32)
    x += colored(len(x), rng) * 10 ** (rng.uniform(-60, -45) / 20)
    return np.clip(x * 32767, -32768, 32767).astype(np.int16)

out = {}
for tag, f in (('natural', 'pos_test_rt'), ('piper', 'pos_test_31'), ('natural-lookalikes', 'neg_test_rt'), ('piper-lookalikes', 'neg_test_41')):
    d = np.load(f'/root/wake-lab/data/gen/{f}.npz', allow_pickle=True)
    clips = d['clips'][:150]
    res = []
    for c in clips:
        x = scene(c)
        m = WakeWordModel(models=['/root/lk-lab/novelo_1500.onnx']); name = m.model_names[0]
        s = np.array([m.predict(x[i:i + 1280])[name] for i in range(0, len(x) - 1279, 1280)])
        r = {'max': float(s.max())}
        for thr in (0.2, 0.3, 0.5, 0.7):
            idx = np.where(s >= thr)[0]
            if len(idx) == 0: continue
            t = (idx[0] + 1) * 1280
            for post in (0.25, 0.5, 0.8):
                r[f'{thr}@{post}'] = ear(x[max(0, t - 28800): t + int(post * 16000)])
        res.append(r)
    out[tag] = res
    print(tag, len(res), flush=True)
json.dump(out, open('/root/lk-lab/clean_check.json', 'w'))
