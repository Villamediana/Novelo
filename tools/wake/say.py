"""Synthesize text with a Piper voice to a 16 kHz mono WAV. Usage: say.py voice "text" out.wav [speaker] [length_scale]"""
import sys, wave, numpy as np
from piper import PiperVoice, SynthesisConfig
from scipy.signal import resample_poly
voice = PiperVoice.load(f"/root/wake-lab/models/piper/{sys.argv[1]}.onnx")
cfg = SynthesisConfig(speaker_id=int(sys.argv[4]) if len(sys.argv) > 4 else None, length_scale=float(sys.argv[5]) if len(sys.argv) > 5 else None)
chunks = [c.audio_float_array for c in voice.synthesize(sys.argv[2], syn_config=cfg)]
x = np.concatenate(chunks); sr = voice.config.sample_rate
g = np.gcd(sr, 16000); y = resample_poly(x, 16000 // g, sr // g)
y = (np.clip(y, -1, 1) * 32767).astype(np.int16)
with wave.open(sys.argv[3], 'wb') as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(y.tobytes())
print(sys.argv[3], len(y) / 16000, 's')
