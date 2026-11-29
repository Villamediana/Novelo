"""Fixture for the app's WakeModelTest: an audio (16 kHz mono int16 WAV) and, block by block, what the phone
must compute — the newest embedding (some of its values) and the classifier's score — made here with
onnxruntime/torch, independently of the Kotlin port.

  fixture.py <classifier.npz> <in.wav> <out_dir> <name>
"""
import sys, json, wave
import numpy as np
sys.path.insert(0, '/root/wake-lab/tools')
from features import mel_stream, embed_windows


def classify(clf, x):
    names = sorted(k for k in clf.files if k.startswith('op'))
    v = x.reshape(-1).astype(np.float64)
    for k in names:
        kind, i = str(clf[k]), k[2:]
        if kind == 'dense':
            v = clf['W' + i].astype(np.float64) @ v + clf['b' + i]
        elif kind == 'layernorm':
            v = (v - v.mean()) / np.sqrt(v.var() + float(clf['eps' + i])) * clf['g' + i] + clf['be' + i]
        elif kind == 'relu':
            v = np.maximum(v, 0)
        elif kind == 'sigmoid':
            v = 1 / (1 + np.exp(-v))
    return float(v[0])


def main(clf_path, wav, out_dir, name):
    clf = np.load(clf_path)
    with wave.open(wav) as w:
        assert w.getframerate() == 16000 and w.getnchannels() == 1
        x = np.frombuffer(w.readframes(w.getnframes()), '<i2')
    blocks = len(x) // 1280
    x = x[: blocks * 1280]
    scores, emb_head = [], []
    # Block b (1-based): the phone has the stream up to 1280*b; its frames are those of mel_stream on that much.
    mel = mel_stream(x)  # frames of blocks 2..: 8 each
    embs = None
    for b in range(1, blocks + 1):
        nframes = 8 * (b - 1)
        if nframes < 76 + 15 * 8:
            scores.append(0.0); emb_head.append(None); continue
        m = mel[:nframes]
        e = embed_windows(m)[-16:]
        scores.append(classify(clf, e))
        emb_head.append([float(v) for v in e[-1][:8]])
    json.dump({'blocks': blocks, 'scores': scores, 'emb_head': emb_head}, open(f'{out_dir}/{name}.json', 'w'))
    with wave.open(f'{out_dir}/{name}.wav', 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(x.astype('<i2').tobytes())
    print(name, 'blocks', blocks, 'max score', max(scores))


if __name__ == '__main__':
    main(*sys.argv[1:5])
