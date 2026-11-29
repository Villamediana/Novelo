"""Train livekit-wakeword's standard model for "Novelo" on our clip cache, on the CPU. Usage: train_novelo.py <steps> <out.onnx> [workers]"""
import sys, time, logging
from dataclasses import replace
import torch
from livekit.wakeword_train.encoders import load_pretrained
from livekit.wakeword_train.export import calibrate, export_streaming
import livekit.wakeword_train.loop as loop
from livekit.wakeword_train.loop import TrainConfig, calibration_logit, default_aug, train
from torch.utils.data import DataLoader as _DataLoader


class _OneProcess(_DataLoader):
    # Without worker processes (each would hold its own copy of the noise pool: too much memory here).
    def __init__(self, *a, **k):
        if not k.get('num_workers'):
            k['prefetch_factor'] = None
        super().__init__(*a, **k)


loop.DataLoader = _OneProcess

if __name__ == '__main__':
    logging.basicConfig(level=logging.INFO, format='%(asctime)s %(message)s')
    torch.set_num_threads(2)
    steps, out = int(sys.argv[1]), sys.argv[2]
    workers = int(sys.argv[3]) if len(sys.argv) > 3 else 2
    start = load_pretrained('standard').bake('Novelo')
    aug = default_aug(start)
    if steps > 0:
        t0 = time.time()
        det = train(start, ['/root/lk-lab/novelo'], TrainConfig(steps=steps, aug=replace(aug, p_party=0.25), workers=workers), device='cpu', log_every=max(1, steps // 20))
        print(f'train {steps} steps in {time.time() - t0:.0f}s', flush=True)
        torch.save(det.state_dict(), out.replace('.onnx', '.pt'))
    else:
        det = start
    t0 = time.time()
    c = calibration_logit(det, target_fpph=0.5, device='cpu', aug=aug)
    print(f'calibration logit {c:.2f} in {time.time() - t0:.0f}s', flush=True)
    export_streaming(calibrate(det.cpu(), c), out, metadata={'wake_word': 'Novelo', 'language': 'pt', 'threshold': '0.5', 'format': 'livekit-wakeword-v2'})
    print('exported', out, flush=True)
