"""Our clips (Piper voices + gpt-realtime voices, look-alikes, Portuguese sentences) in livekit-wakeword's clip cache,
so training needs no LiveKit TTS. Positives: the word ends at `ends`."""
import io, json, os, shutil
from pathlib import Path
import numpy as np, soundfile as sf
import pyarrow.parquet as pq
from scipy.signal import resample_poly

G = '/root/wake-lab/data/gen/'
DATASET = '/root/lk-lab/novelo'
CACHE = Path.home() / '.cache' / 'livekit-wakeword' / 'clipsets' / DATASET.strip('/').replace('/', '_')

def pack(items):
    audio, offs, lens, starts, ends, pos = [], [], [], [], [], 0
    for x, s, e in items:
        x = np.asarray(x, np.int16)
        audio.append(x); offs.append(pos); lens.append(len(x)); starts.append(int(s)); ends.append(int(min(e, len(x))))
        pos += len(x)
    return {'audio': np.concatenate(audio), 'offsets': np.array(offs, np.int64), 'lengths': np.array(lens, np.int64), 'starts': np.array(starts, np.int64), 'ends': np.array(ends, np.int64)}

def clips(name, drop=()):
    d = np.load(G + name + '.npz', allow_pickle=True)
    return [(c, max(0, int(e) - 12000), int(e)) for i, (c, e) in enumerate(zip(d['clips'], d['ends'])) if i not in drop]

bad = {s: set(json.load(open(f'{G}bad_{s}.json'))['bad']) for s in (21, 22)}
pos = clips('pos_train_11') + clips('pos_train_12') + clips('pos_train_rt') * 10   # the natural voices weigh more
adv = clips('neg_train_21', bad[21]) + clips('neg_train_22', bad[22]) + clips('neg_train_rt') * 5
# Everyday Portuguese sentences (other readers than the tests'), whole utterances.
speech = []
t = pq.ParquetFile('/root/wake-lab/data/mlsfull/pt_9h.parquet')
for g in range(t.num_row_groups):
    for row in t.read_row_group(g, columns=['audio', 'transcript']).to_pylist():
        if 'novelo' in row['transcript']: continue
        x, sr = sf.read(io.BytesIO(row['audio']['bytes']), dtype='float32')
        x16 = (np.clip(x / (np.abs(x).max() + 1e-9) * 0.7, -1, 1) * 32767).astype(np.int16)
        speech.append((x16, 0, len(x16)))
    if len(speech) >= 600: break
shutil.rmtree(CACHE, ignore_errors=True)
for cat, items in (('positive', pos), ('adversarial', adv), ('speech', speech)):
    (CACHE / cat).mkdir(parents=True, exist_ok=True)
    for k, v in pack(items).items():
        np.save(CACHE / cat / f'{k}.npy', v)
    print(cat, len(items))
Path(DATASET).mkdir(parents=True, exist_ok=True)
print('cache', CACHE)
