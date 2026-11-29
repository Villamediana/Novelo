"""Scores of a livekit-wakeword ONNX model on a WAV, 80 ms at a time from a fresh start (the app's WakeOnnxTest compares)."""
import sys, json, wave
import numpy as np
from livekit.wakeword import WakeWordModel
model, wav, out = sys.argv[1:4]
with wave.open(wav) as w:
    x = np.frombuffer(w.readframes(w.getnframes()), '<i2')
x = x[: len(x) // 1280 * 1280]
m = WakeWordModel(models=[model]); name = m.model_names[0]
scores = [float(m.predict(x[i:i + 1280])[name]) for i in range(0, len(x), 1280)]
json.dump({'blocks': len(scores), 'scores': scores}, open(out, 'w'))
print(len(scores), 'max', max(scores))
