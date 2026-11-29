#!/bin/bash
cd /root/wake-lab
export THREADS=1
p() { timeout 3600 ./venv/bin/python tools/features.py clips "$@" > "logs/feat_$(basename $2 .npy).log" 2>&1; }
p data/gen/pos_test_rt.npz data/feat2/pos_test_rt.npy pos 6 321 --test
p data/gen/neg_test_rt.npz data/feat2/neg_test_rt.npy neg 4 421 --test
p data/gen/pos_train_rt.npz data/feat2/pos_train_rt.npy pos 12 121
p data/gen/neg_train_rt.npz data/feat2/neg_train_rt.npy neg 6 221
echo done
