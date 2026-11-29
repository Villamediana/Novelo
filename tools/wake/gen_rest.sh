#!/bin/bash
# What is left after the first run (seed 11 finished by itself): in a memory-capped scope.
cd /root/wake-lab
run() { timeout 3600 ./venv/bin/python tools/gen.py "$@" > logs/gen_$1_$2_$4.log 2>&1; }
while pgrep -f "[g]en.py pos train 4000 11" > /dev/null; do sleep 5; done
run pos train 4000 12 & run neg train 4000 21 & wait
run neg train 4000 22 & run pos test 500 31 & wait
run neg test 500 41
echo done
