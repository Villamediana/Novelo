"""Synthesize "Novelo" (positives) and look-alike words (negatives) with many Piper voices.

Writes data/gen/<set>.npz with a list of int16 16 kHz clips and, for each, where the wake word
ends (positives) and its voice. Held-out voices go to the *_test sets only.
Usage: gen.py <pos|neg> <train|test> <count> <seed>
"""
import sys, json, random, time
import numpy as np
from piper import PiperVoice, SynthesisConfig
from piper.phonemize_espeak import EspeakPhonemizer
from scipy.signal import resample_poly

kind, split, count, seed = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
rng = random.Random(seed)
ESPEAK = EspeakPhonemizer()
P = '/root/wake-lab/models/piper/'

# voice -> (number of speakers, held-out speakers or all)
VOICES = {
    'pt_BR-cadu-medium': 1, 'pt_BR-edresson-low': 1, 'pt_BR-faber-medium': 1, 'pt_BR-jeff-medium': 1, 'pt_PT-tugão-medium': 1,
    'es_ES-davefx-medium': 1, 'es_ES-sharvard-medium': 2, 'es_MX-ald-medium': 1, 'es_MX-claude-high': 1, 'es_AR-daniela-high': 1,
    'es_ES-mls_10246-low': 1, 'es_ES-mls_9972-low': 1, 'it_IT-paola-medium': 1, 'it_IT-serena-medium': 1, 'it_IT-riccardo-x_low': 1,
    'en_US-libritts_r-medium': 904, 'en_GB-vctk-medium': 109, 'en_US-arctic-medium': 18, 'en_GB-aru-medium': 12,
}
HELD = {'pt_BR-jeff-medium': None, 'es_MX-claude-high': None, 'it_IT-serena-medium': None,
        'en_US-libritts_r-medium': set(range(850, 904)), 'en_GB-vctk-medium': set(range(100, 109)), 'en_US-arctic-medium': {17}, 'en_GB-aru-medium': {11}}

def held(voice, spk):
    if voice not in HELD: return False
    h = HELD[voice]
    return True if h is None else spk in h

# The wake word, as people may say it: "no-VÊ-lo" (closed e) mostly, some open e, final u/o.
WAKE = ['novˈelʊ'] * 6 + ['novˈelu'] * 3 + ['novˈelo'] * 2 + ['nˌovˈelʊ'] * 2 + ['novˈɛlʊ'] * 2 + ['nʊvˈelʊ', 'novˈeːlʊ', 'nˌovˈelʊ!', 'novˈelʊ?']
PREFIX = ['ˈeɪ ', 'ˈoɪ ', 'ˈo ', 'ˈɔ ', 'ˈeɪ, ', 'ˈokeɪ ']
# Look-alikes and near words (Portuguese text, said by each voice through pt-br phonemes).
NEG_WORDS = ('novela novelas novelinha novena nove novembro novidade novato novo nova novos nuvem nuvens novilho '
             'modelo cabelo martelo castelo amarelo Marcelo belo selo pelo gelo camelo Ângelo Otelo duelo apelo revelo nivelo '
             'vela velo velho no velho no vento novelista Nobel navalha louvado novela das nove '
             'noveleiro novelado ao vê-lo no céu nove e meia Novaes nem vê-lo como vê-lo para vê-lo '
             'Nicolau Noêmia volto vulto Vanessa no meio novena cabelos marmelo').split(' ')
assert not any(w.lower() in ('novelo', 'novelos') for w in NEG_WORDS)
NEG_PHRASES = ['a novela das nove', 'vi na novela', 'ele é um modelo', 'cortei o cabelo', 'nove horas', 'em novembro',
               'nada de novo', 'quero vê-lo amanhã', 'no velório', 'o martelo caiu', 'castelo amarelo', 'o Marcelo ligou',
               'uma novela nova', 'que novidade', 'não vou vê-lo', 'nuvem de chuva', 'nove e meia', 'o novato chegou',
               'só para vê-lo', 'o cabelo dela', 'novena de natal', 'assisti a novela', 'novela mexicana']
# What may come right after the wake word.
AFTER = ['lembra de comprar leite', 'que horas são', 'anota isso', 'o que eu tenho hoje', 'cria uma tarefa', 'me lembra amanhã',
         'recuérdame comprar pan', 'remind me to call mom', 'marca como feito']

def phon(text):
    return [p for s in ESPEAK.phonemize('pt-br', text) for p in s]

voices = {}
def voice(name):
    # At most two voices in memory (each is ~200 MB loaded): the machine also runs production.
    if name not in voices:
        while len(voices) >= 2: voices.pop(next(iter(voices)))
        voices[name] = PiperVoice.load(P + name + '.onnx')
    return voices[name]

def synth(name, spk, phonemes, ls, ns, nw):
    v = voice(name)
    ids = v.phonemes_to_ids(phonemes)
    cfg = SynthesisConfig(speaker_id=spk if VOICES[name] > 1 else None, length_scale=ls, noise_scale=ns, noise_w_scale=nw)
    x = v.phoneme_ids_to_audio(ids, cfg)
    if isinstance(x, tuple): x = x[0]
    sr = v.config.sample_rate
    g = np.gcd(sr, 16000)
    return resample_poly(np.asarray(x, dtype=np.float32), 16000 // g, sr // g)

def trim(x, thr=0.01):
    a = np.abs(x); idx = np.where(a > thr * max(a.max(), 1e-6) * 3)[0]
    if not len(idx): return x
    return x[max(0, idx[0] - 160): idx[-1] + 160]

names = [n for n in VOICES]
clips, ends, meta = [], [], []
t0 = time.time()
name, run = None, 0
while len(clips) < count:
    if run <= 0:
        name, run = rng.choice(names), rng.randint(20, 60)
    run -= 1
    n = VOICES[name]
    spk = rng.randrange(n)
    if held(name, spk) != (split == 'test'):
        continue
    ls, ns, nw = rng.uniform(0.8, 1.35), rng.uniform(0.35, 0.95), rng.uniform(0.4, 1.1)
    try:
        if kind == 'pos':
            w = list(rng.choice(WAKE))
            # Natives may also read it their own way (es: noβelo, it: novɛllo).
            if name.startswith(('es_', 'it_')) and rng.random() < 0.4:
                lang = 'es' if name.startswith('es_') else 'it'
                w = [p for s in ESPEAK.phonemize(lang, 'Novelo') for p in s]
            pre = list(rng.choice(PREFIX)) if rng.random() < 0.25 else []
            x = trim(synth(name, spk, pre + w, ls, ns, nw))
            end = len(x)
            if rng.random() < 0.35:
                tail = trim(synth(name, spk, phon(rng.choice(AFTER)), ls, ns, nw))
                gap = np.zeros(int(rng.uniform(0.0, 0.25) * 16000), dtype=np.float32)
                x = np.concatenate([x, gap, tail])
        else:
            text = rng.choice(NEG_WORDS) if rng.random() < 0.7 else rng.choice(NEG_PHRASES)
            x = trim(synth(name, spk, phon(text), ls, ns, nw))
            end = len(x)
    except Exception as e:
        print('skip', name, spk, e); continue
    peak = np.abs(x).max()
    if peak < 1e-3: continue
    x = x / peak * rng.uniform(0.3, 0.95)
    clips.append((x * 32767).astype(np.int16)); ends.append(end); meta.append(f'{name}#{spk}')
    if len(clips) % 500 == 0: print(len(clips), f'{time.time() - t0:.0f}s', flush=True)

out = f'/root/wake-lab/data/gen/{kind}_{split}_{seed}.npz'
np.savez(out, clips=np.array(clips, dtype=object), ends=np.array(ends), meta=np.array(meta))
print('wrote', out, len(clips), f'{time.time() - t0:.0f}s')
