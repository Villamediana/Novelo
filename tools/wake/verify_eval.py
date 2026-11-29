"""Stage 1 (livekit-wakeword ONNX) at a low line + stage 2 (Vosk small-pt, grammar) on the window around each
fire, on the simulated days (eval_stream.py) — recall and false wakes. Usage: verify_eval.py <model.onnx>"""
import sys, json, os, types
import numpy as np
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
model_path = sys.argv[1]
sys.argv = [sys.argv[0], model_path, '25', '5']
ev = types.ModuleType('ev')
exec(open('/root/lk-lab/eval_stream.py').read().split('\nfor tag, (p, q) in')[0], ev.__dict__)
vm = Model('/root/wake-lab/verify/models/vosk-model-small-pt-0.3')
GRAMMARS = {
    'g1': ["novelo", "[unk]"],
    'g2': ["novelo", "novela", "novelas", "novelos", "modelo", "cabelo", "nobel", "novo", "nove", "velho", "[unk]"],
}
PRE, POST = int(1.8 * 16000), int(0.25 * 16000)

def verify(x16, t, grammar):
    w = x16[max(0, t - PRE): t + POST]
    rec = KaldiRecognizer(vm, 16000, json.dumps(grammar))
    rec.SetWords(True)
    rec.AcceptWaveform(w.tobytes())
    r = json.loads(rec.FinalResult())
    words = r.get('result', [])
    conf = max([x['conf'] for x in words if x['word'] == 'novelo'], default=0.0)
    return conf

def acts(s, thr, patience):
    above = s >= thr
    for k in range(1, patience):
        above = above & np.concatenate([[False] * k, (s >= thr)[:-k]])
    out, last = [], -10 ** 9
    for i in np.where(above)[0]:
        end = (i + 1) * 1280
        if end - last >= 32000: out.append(end); last = end
    return np.array(out, dtype=np.int64)

saved = np.load('/root/lk-lab/fine_days.npz')
rows = []
for tag, (p, q), seeds in (('natural', ('pos_test_rt', 'neg_test_rt'), (5, 6, 7)), ('piper', ('pos_test_31', 'neg_test_41'), (5,))):
    for seed in seeds:
        ev.rng = np.random.default_rng(seed)
        x16, ends, negs, hours = ev.day(f'/root/wake-lab/data/gen/{p}.npz', f'/root/wake-lab/data/gen/{q}.npz')
        s = saved[f'{tag}{seed}_s']; ends = np.array(ends)
        for thr in (0.2, 0.3, 0.4, 0.5):
            for pat in (1, 2):
                for t in acts(s, thr, pat):
                    true = bool(np.any((t >= ends - 8000) & (t <= ends + 16000)))
                    la = any(lo - 4000 <= t <= hi + 8000 for lo, hi in negs)
                    c = {g: verify(x16, int(t), gr) for g, gr in GRAMMARS.items()}
                    rows.append(dict(tag=tag, seed=seed, thr=thr, pat=pat, t=int(t), true=true, la=la, **c))
        rows.append(dict(tag=tag, seed=seed, n=len(ends), nla=len(negs), hours=hours))
        print(tag, seed, 'done', flush=True)
json.dump(rows, open('/root/lk-lab/verify_rows.json', 'w'))
