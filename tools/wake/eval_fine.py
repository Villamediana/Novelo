"""Finer look at a livekit-wakeword model: scores saved once, thresholds swept finely, and false alarms on more held-out
speech. Usage: eval_fine.py <model.onnx> days|speech <out.npz>"""
import sys
import numpy as np
model_path, what, out = sys.argv[1], sys.argv[2], sys.argv[3]
sys.argv = [sys.argv[0], model_path, '25', '5']
import os, types
# eval_stream.py's simulated day and scoring, without its own report.
ev = types.ModuleType('ev')
exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'eval_stream.py')).read().split('\nfor tag, (p, q) in')[0], ev.__dict__)
res = {}
if what == 'days':
    for tag, (p, q), seeds in (('natural', ('pos_test_rt', 'neg_test_rt'), (5, 6, 7)), ('piper', ('pos_test_31', 'neg_test_41'), (5,))):
        for seed in seeds:
            ev.rng = np.random.default_rng(seed)
            x16, ends, negs, hours = ev.day(f'/root/wake-lab/data/gen/{p}.npz', f'/root/wake-lab/data/gen/{q}.npz')
            res[f'{tag}{seed}_s'] = ev.scores(x16); res[f'{tag}{seed}_ends'] = np.array(ends)
            res[f'{tag}{seed}_negs'] = np.array(negs); res[f'{tag}{seed}_hours'] = hours
            print(tag, seed, 'done', flush=True)
else:
    rng = np.random.default_rng(11)
    speech = ev.load_speech('/root/wake-lab/data/mlsfull/pt_test.parquet', 150, rng)
    s = []
    for x in np.array_split(np.concatenate(speech), 6):
        x16 = (x / (np.abs(x).max() + 1e-9) * 0.5 * 32767).astype(np.int16)
        s.append(ev.scores(x16))
        print('speech part', len(s), flush=True)
    res['speech_s'] = np.concatenate(s)
np.savez(out, **res)
print('saved', out)
