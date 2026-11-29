"""Trains the "Novelo" classifier on the embeddings (16 × 96 → one score) and says how it does.

Data (all made by features.py, the phone's own way):
  positives: synthetic "Novelo" (many voices, rooms, noise); held-out voices (pos_test) only for choosing and testing;
  negatives: look-alike words (novela, modelo, cabelo…), real Portuguese speech (MLS), ACAV100M (speech, music, noise).
Against memorizing (the first try did): a small net with dropout, noise on the features, and the start of each
positive window (before the word) swapped for a negative's — the word is at the end, what came before is anything.
The checkpoint kept is the one that catches most held-out voices at the threshold where real held-out speech fires
about once an hour.

  train.py <out.npz> [steps]
"""
import sys, glob, json, os, ast
import numpy as np
import torch
from torch import nn

torch.set_num_threads(int(os.environ.get('THREADS', '2')))
torch.manual_seed(0)
F = '/root/wake-lab/data/feat2/'
rng = np.random.default_rng(0)


def load(pattern):
    files = sorted(glob.glob(F + pattern))
    # Kept in half precision (memory): each batch becomes float32 when it is used.
    return np.concatenate([np.load(f).astype(np.float16) for f in files]) if files else np.zeros((0, 16, 96), np.float16)


def acav_all():
    path = '/root/wake-lab/data/feat/acav_part.npy'
    f = open(path, 'rb'); f.read(8); hl = int.from_bytes(f.read(2), 'little'); ast.literal_eval(f.read(hl).decode()); off = f.tell()
    rows = (os.path.getsize(path) - off) // (16 * 96 * 2)
    return np.memmap(path, dtype='<f2', mode='r', offset=off, shape=(rows, 16, 96))


class Net(nn.Module):
    def __init__(self, width=32, drop=0.3):
        super().__init__()
        self.layers = nn.Sequential(
            nn.Flatten(), nn.Linear(16 * 96, width), nn.LayerNorm(width), nn.ReLU(), nn.Dropout(drop),
            nn.Linear(width, width), nn.LayerNorm(width), nn.ReLU(), nn.Linear(width, 1))

    def forward(self, x):
        return self.layers(x).squeeze(-1)


def scores(net, x, bs=4096):
    net.eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(x), bs):
            out.append(torch.sigmoid(net(torch.from_numpy(np.asarray(x[i:i + bs], np.float32)))).numpy())
    net.train()
    return np.concatenate(out) if out else np.zeros(0)


def false_alarms(s, bounds, thr, refractory=25):
    """Activations on continuous windows (stride 80 ms): a run above the threshold is one, then 2 s of rest."""
    n = 0
    for a, b in zip(bounds[:-1], bounds[1:]):
        i = a
        while i < b:
            if s[i] >= thr:
                n += 1; i += refractory
            else:
                i += 1
    return n


def take(a, n):
    idx = np.sort(rng.integers(len(a), size=n))
    return np.asarray(a[idx], np.float32)


def main(out, steps):
    pos = load('pos_train_*.npy'); adv = load('neg_train_*.npy')
    sp = np.concatenate([np.load(f, mmap_mode='r') for f in sorted(glob.glob(F + 'speech_train*.npy')) if 'bounds' not in f])
    ac = acav_all()
    # Held-out voices, each kind on its own: Piper's (pos_test_31) and the natural ones of gpt-realtime (pos_test_rt).
    tests = {f.split('/')[-1][:-4]: np.load(f).astype(np.float16) for f in sorted(glob.glob(F + 'pos_test_*.npy'))}
    pos_t = np.concatenate(list(tests.values()))
    adv_t = load('neg_test_*.npy')
    if not len(adv_t):
        k = len(adv) // 10
        adv, adv_t = adv[:-k], adv[-k:]
    sp_t = np.load(F + 'speech_test.npy', mmap_mode='r'); sp_tb = np.load(F + 'speech_test_bounds.npy')
    hours_sp = len(sp_t) * 0.08 / 3600
    print('train: pos', len(pos), 'adv', len(adv), 'speech', len(sp), 'acav', len(ac), '| test: pos', len(pos_t), 'adv', len(adv_t), 'speech', len(sp_t), f'({hours_sp:.1f} h)', flush=True)
    net = Net()
    opt = torch.optim.AdamW(net.parameters(), lr=1e-3, weight_decay=1e-2)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=steps, eta_min=1e-5)
    bce = nn.BCEWithLogitsLoss(reduction='none')
    hard = None
    best = (-1.0, None, None)
    for step in range(1, steps + 1):
        P = np.asarray(pos[rng.integers(len(pos), size=256)], np.float32)
        Ns = [np.asarray(adv[rng.integers(len(adv), size=160)], np.float32), take(sp, 288), take(ac, 320)]
        if hard is not None:
            Ns.append(hard[rng.integers(len(hard), size=128)])
        N = np.concatenate(Ns)
        # What comes before the word is anything: the first 4–9 frames of half the positives from a negative.
        swap = rng.random(len(P)) < 0.5
        k = rng.integers(4, 10, size=len(P))
        donors = N[rng.integers(len(N), size=len(P))]
        for i in np.where(swap)[0]:
            P[i, :k[i]] = donors[i, :k[i]]
        x = np.concatenate([P, N])
        x += rng.normal(0, 1.5, size=x.shape).astype(np.float32)
        y = torch.cat([torch.ones(len(P)), torch.zeros(len(N))])
        # False alarms cost more as training goes on: the negatives' weight climbs.
        wneg = 1.0 + 7.0 * min(1.0, step / (0.5 * steps))
        w = torch.cat([torch.ones(len(P)), torch.full((len(N),), wneg)])
        loss = (bce(net(torch.from_numpy(x)), y) * w).mean()
        opt.zero_grad(); loss.backward(); opt.step(); sched.step()
        if step % 1000 == 0 or step == steps:
            # Hard negatives: what scores highest among the speech and look-alikes is seen more from here on.
            pool = np.concatenate([np.asarray(adv, np.float32), take(sp, 60000)])
            s = scores(net, pool)
            hard = pool[np.argsort(-s)[:3000]]
            # Choosing: recall on held-out voices at the threshold where held-out speech fires ~1/h.
            st = scores(net, sp_t)
            thr = 0.995
            for cand in np.linspace(0.5, 0.995, 34):
                if false_alarms(st, sp_tb, cand) / hours_sp <= 1.0:
                    thr = cand; break
            each = {k: float((scores(net, v) >= thr).mean()) for k, v in tests.items()}
            rec = float(np.mean(list(each.values())))
            print(f'step {step} loss {loss.item():.4f} | thr for ~1 FA/h {thr:.3f} → held-out recall {rec:.3f} {json.dumps({k: round(v, 3) for k, v in each.items()})}', flush=True)
            if rec > best[0]:
                best = (rec, {kk: v.clone() for kk, v in net.state_dict().items()}, thr)
    net.load_state_dict(best[1])
    print(f'kept: recall {best[0]:.3f} at {best[2]:.3f}', flush=True)

    # ── how it does ──
    sp_s = scores(net, sp_t)
    val = np.load('/root/wake-lab/data/feat/validation_set_features.npy', mmap_mode='r')
    val_w = np.lib.stride_tricks.sliding_window_view(np.asarray(val), (16, 96))[:, 0]
    val_s = scores(net, val_w)
    hours_val = len(val_w) * 0.08 / 3600
    p_s = scores(net, pos_t); a_s = scores(net, adv_t)
    report = {'hours_speech_test': round(hours_sp, 2), 'hours_acav_val': round(hours_val, 2), 'kept_threshold': round(float(best[2]), 3), 'by_threshold': []}
    for thr in [0.5, 0.7, 0.8, 0.9, 0.95, 0.98, 0.99, 0.995]:
        report['by_threshold'].append({
            'thr': thr, 'recall_heldout': round(float((p_s >= thr).mean()), 4),
            **{f'recall_{k}': round(float((scores(net, v) >= thr).mean()), 4) for k, v in tests.items()},
            'adv_test_fp': round(float((a_s >= thr).mean()), 4),
            'fa_per_h_speech': round(false_alarms(sp_s, sp_tb, thr) / hours_sp, 3),
            'fa_per_h_acav': round(false_alarms(val_s, [0, len(val_s)], thr) / hours_val, 3),
        })
    for r in report['by_threshold']:
        print(r, flush=True)
    net.eval()
    ops = {}
    k = 0
    for m in net.layers:
        if isinstance(m, nn.Linear):
            ops[f'op{k:02d}'] = 'dense'; ops[f'W{k:02d}'] = m.weight.detach().numpy(); ops[f'b{k:02d}'] = m.bias.detach().numpy(); k += 1
        elif isinstance(m, nn.LayerNorm):
            ops[f'op{k:02d}'] = 'layernorm'; ops[f'g{k:02d}'] = m.weight.detach().numpy(); ops[f'be{k:02d}'] = m.bias.detach().numpy(); ops[f'eps{k:02d}'] = m.eps; k += 1
        elif isinstance(m, nn.ReLU):
            ops[f'op{k:02d}'] = 'relu'; k += 1
    ops[f'op{k:02d}'] = 'sigmoid'
    np.savez(out, frames=16, **ops)
    torch.save(net.state_dict(), out.replace('.npz', '.pt'))
    json.dump(report, open(out.replace('.npz', '.json'), 'w'), indent=1)
    print('saved', out, flush=True)


if __name__ == '__main__':
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 8000)
