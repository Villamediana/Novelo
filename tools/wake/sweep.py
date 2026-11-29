"""Thresholds swept on saved scores (eval_fine.py). Usage: sweep.py fine_days.npz fine_speech.npz"""
import sys
import numpy as np
d = np.load(sys.argv[1]); sp = np.load(sys.argv[2])['speech_s']


def acts(s, thr, patience):
    above = s >= thr
    for k in range(1, patience):
        above = above & np.concatenate([[False] * k, (s >= thr)[:-k]])
    out, last = [], -10 ** 9
    for i in np.where(above)[0]:
        end = (i + 1) * 1280
        if end - last >= 32000:
            out.append(end); last = end
    return np.array(out, dtype=np.int64)


thrs = [0.5, 0.6, 0.65, 0.7, 0.75, 0.8, 0.85]
for patience in (1, 2, 3):
    print(f'-- patience {patience}')
    for thr in thrs:
        row = []
        for tag in ('natural', 'piper'):
            hit = n = la = nla = 0; other = []; hours = 0
            for key in [k[:-2] for k in d.files if k.startswith(tag) and k.endswith('_s')]:
                s, ends, negs = d[key + '_s'], d[key + '_ends'], d[key + '_negs']; hours += float(d[key + '_hours'])
                a = acts(s, thr, patience); used = set()
                for we in ends:
                    m = np.where((a >= we - 8000) & (a <= we + 16000))[0]
                    if len(m): hit += 1; used.update(m.tolist())
                n += len(ends)
                for lo, hi in negs:
                    m = np.where((a >= lo) & (a <= hi + 8000))[0]
                    if len(m): la += 1; used.update(m.tolist())
                nla += len(negs)
                for j, t in enumerate(a):
                    if j in used: continue
                    prev = ends[ends <= t]
                    other.append('dup' if len(prev) and t - prev[-1] < 5 * 16000 else 'bg')
            row.append(f'{tag}: hit {hit}/{n} ({hit / n:.2f}) look-alikes {la}/{nla} bg {other.count("bg")} ({other.count("bg") / hours:.1f}/h) dup {other.count("dup")}')
        fa = len(acts(sp, thr, patience)); h = len(sp) * 0.08 / 3600
        print(f'thr {thr}: ' + ' | '.join(row) + f' | speech {fa} in {h * 60:.0f} min ({fa / h:.2f}/h)')
