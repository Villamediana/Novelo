#!/bin/bash
cd /root/wake-lab
export THREADS=1
p() { timeout 5400 ./venv/bin/python tools/features.py clips "$@" > "logs/feat_$(basename $2 .npy).log" 2>&1; }
p data/gen/pos_test_31.npz data/feat2/pos_test_31.npy pos 3 311 --test &
p data/gen/pos_train_11.npz data/feat2/pos_train_11.npy pos 2 111 &
wait
p data/gen/pos_train_12.npz data/feat2/pos_train_12.npy pos 2 112
timeout 3600 ./venv/bin/python tools/features.py speech data/mlsfull/pt_train0.parquet data/feat2/speech_train2.npy 150 9 > logs/feat_speech_train2.log 2>&1
echo done
