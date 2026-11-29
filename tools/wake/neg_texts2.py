"""Replays gen.py's random sequence for a negatives set, matching the voices it really wrote (a clip that came out
silent was skipped without drawing its level: found by trying the skip at each step until the voices agree again).
Prints the indices (in the npz) of clips that say the wake word itself ("novelo", "novelos")."""
import sys, random, json
import numpy as np
src = open('/root/wake-lab/tools/gen.py').read()
head = src[:src.index("names = [n for n in VOICES]")]
ns = {}
exec(compile(head.replace("from piper import PiperVoice, SynthesisConfig", "").replace("from piper.phonemize_espeak import EspeakPhonemizer", "EspeakPhonemizer = lambda: None").replace("kind, split, count, seed = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])", "kind, split, count, seed = 'neg', 'train', 0, 0"), 'gen', 'exec'), ns)
VOICES, held, NEG_WORDS, NEG_PHRASES = ns['VOICES'], ns['held'], ns['NEG_WORDS'], ns['NEG_PHRASES']
split, seed, npz = sys.argv[1], int(sys.argv[2]), sys.argv[3]
meta = [str(m) for m in np.load(npz, allow_pickle=True)['meta']]
names = list(VOICES)

def attempts(rng, name, run):
    """One attempt: returns (rng after the text draw, name, run, voice or None if held-out, text)."""
    if run <= 0:
        name, run = rng.choice(names), rng.randint(20, 60)
    run -= 1
    spk = rng.randrange(VOICES[name])
    if held(name, spk) != (split == 'test'):
        return name, run, None, None
    rng.uniform(0.8, 1.35); rng.uniform(0.35, 0.95); rng.uniform(0.4, 1.1)
    text = rng.choice(NEG_WORDS) if rng.random() < 0.7 else rng.choice(NEG_PHRASES)
    return name, run, f'{name}#{spk}', text

def run_from(state, name, run, k, skips, limit):
    """Simulates from clip k; [skips]: attempt numbers (absolute) that were silent. Returns texts or None on mismatch."""
    rng = random.Random(); rng.setstate(state)
    out = []
    a = 0
    while k + len(out) < min(len(meta), limit):
        name, run, voice, text = attempts(rng, name, run)
        if voice is None:
            continue
        a += 1
        if a in skips:
            continue
        rng.uniform(0.3, 0.95)
        if voice != meta[k + len(out)]:
            return None, a
        out.append(text)
    return out, a

rng = random.Random(seed)
state, name, run = rng.getstate(), None, 0
texts = []
skips = set()
# Greedy with repair: on a mismatch, try one skip at each of the last attempts before it.
while len(texts) < len(meta):
    got, at = run_from(state, name, run, 0, skips, len(meta))
    if got is not None:
        texts = got
        break
    fixed = False
    for s in range(at, max(0, at - 80), -1):
        if s in skips:
            continue
        trial = skips | {s}
        g2, at2 = run_from(state, name, run, 0, trial, len(meta))
        if g2 is not None or at2 > at + 40:
            skips = trial
            fixed = True
            break
    if not fixed:
        print(json.dumps({'error': 'no repair', 'at': at}))
        sys.exit(1)
bad = [i for i, t in enumerate(texts) if t.lower() in ('novelo', 'novelos')]
print(json.dumps({'count': len(texts), 'skips': sorted(skips), 'bad': bad}))
