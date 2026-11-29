#!/bin/bash
# Features for each set as soon as it is generated, one at a time.
cd /root/wake-lab
export THREADS=1
f() { # in out kind copies seed [--test]
  while [ ! -f "$1" ]; do sleep 10; done
  [ -f "$2" ] || timeout 5400 ./venv/bin/python tools/features.py clips "$1" "$2" $3 $4 $5 $6 > "logs/feat_$(basename $2 .npy).log" 2>&1
}
f data/gen/neg_train_21.npz data/feat2/neg_train_21.npy neg 1 201
f data/gen/pos_train_12.npz data/feat2/pos_train_12.npy pos 2 102
f data/gen/pos_test_31.npz data/feat2/pos_test_31.npy pos 3 301 --test
f data/gen/neg_test_41.npz data/feat2/neg_test_41.npy neg 2 401 --test
f data/gen/neg_train_22.npz data/feat2/neg_train_22.npy neg 1 202
echo done
