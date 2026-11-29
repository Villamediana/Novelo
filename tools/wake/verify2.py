"""verify_eval.py again: grammars without the pieces of the word, and windows that reach past its end."""
import sys, json, types
import numpy as np
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
sys.argv = [sys.argv[0], '/root/lk-lab/novelo_1500.onnx', '25', '5']
ev = types.ModuleType('ev')
exec(open('/root/lk-lab/eval_stream.py').read().split('\nfor tag, (p, q) in')[0], ev.__dict__)
vm = Model('/root/Novelo/app/src/main/assets/wake/ear')
G = {'g3': ["novelo", "novela", "novelas", "modelo", "cabelo", "nobel", "[unk]"], 'g1': ["novelo", "[unk]"]}
CONF = [('g3', 0.25), ('g3', 0.5), ('g3', 0.8), ('g1', 0.5)]
PRE = int(1.8 * 16000)
recs = {g: KaldiRecognizer(vm, 16000, json.dumps(gr)) for g, gr in G.items()}
for r in recs.values(): r.SetWords(True)

def verify(x16, t, g, post):
    w = x16[max(0, t - PRE): t + int(post * 16000)]
    r = recs[g]; r.Reset()
    r.AcceptWaveform(w.tobytes())
    words = json.loads(r.FinalResult()).get('result', [])
    return max([x['conf'] for x in words if x['word'] == 'novelo'], default=0.0)

def acts(s, thr):
    out, last = [], -10 ** 9
    for i in np.where(s >= thr)[0]:
        end = (i + 1) * 1280
        if end - last >= 32000: out.append(end); last = end
    return np.array(out, dtype=np.int64)

saved = np.load('/root/lk-lab/fine_days.npz')
out = {'days': [], 'meta': [], 'speech': []}
for tag, (p, q), seeds in (('natural', ('pos_test_rt', 'neg_test_rt'), (5, 6, 7)), ('piper', ('pos_test_31', 'neg_test_41'), (5,))):
    for seed in seeds:
        ev.rng = np.random.default_rng(seed)
        x16, ends, negs, hours = ev.day(f'/root/wake-lab/data/gen/{p}.npz', f'/root/wake-lab/data/gen/{q}.npz')
        s = saved[f'{tag}{seed}_s']; ends = np.array(ends)
        for thr in (0.2, 0.3, 0.4):
            for t in acts(s, thr):
                true = bool(np.any((t >= ends - 8000) & (t <= ends + 16000)))
                out['days'].append(dict(tag=tag, thr=thr, true=true, **{f'{g}@{post}': verify(x16, int(t), g, post) for g, post in CONF}))
        out['meta'].append(dict(tag=tag, n=len(ends), hours=hours))
        print(tag, seed, flush=True)
sp = np.load('/root/lk-lab/fine_speech.npz')['speech_s']
rng = np.random.default_rng(11)
speech = ev.load_speech('/root/wake-lab/data/mlsfull/pt_test.parquet', 150, rng)
off = 0
for x in np.array_split(np.concatenate(speech), 6):
    p16 = (x / (np.abs(x).max() + 1e-9) * 0.5 * 32767).astype(np.int16)
    n = len(range(0, len(p16) - 1279, 1280)); s = sp[off:off + n]; off += n
    for thr in (0.2, 0.3, 0.4):
        for t in acts(s, thr):
            out['speech'].append(dict(thr=thr, **{f'{g}@{post}': verify(p16, int(t), g, post) for g, post in CONF}))
out['speech_hours'] = len(sp) * 0.08 / 3600
json.dump(out, open('/root/lk-lab/verify2.json', 'w'))
print('done')
