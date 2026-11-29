# A palavra “Novelo” (comando de voz, 1.85)

Como o detector do app (`app/src/main/java/com/villamediana/novelo/wake/WakeModel.kt`, pesos em
`app/src/main/assets/wake.bin`) foi feito, e como refazer. Tudo em CPU; nas 2 vCPUs do VPS, ~1 h 30.

## O que é

O jeito do [openWakeWord](https://github.com/dscripka/openWakeWord) (Apache 2.0): o embedding de fala do Google
(`speech_embedding`, congelado) e um classificador pequeno nosso por cima. A cada 80 ms: 8 quadros mel, um
embedding (96 números) dos últimos 76 quadros, e a nota dos últimos 16 embeddings (1,3 s). O app faz tudo em
Kotlin (sem biblioteca nativa) e `WakeModelTest` confere quadro a quadro com o Python daqui.

## Os passos

```bash
python3 -m venv venv && ./venv/bin/pip install -r requirements.txt   # torch da página CPU
# vozes Piper (rhasspy/piper-voices): as de VOICES em gen.py, em models/piper/
# dados: MLS português (facebook/multilingual_librispeech: 9_hours, dev, test), MIT RIR (16 kHz),
#        openwakeword_features (validation_set_features.npy e o começo do ACAV100M, ~2 GB por Range)

# 1. falas sintéticas: "Novelo" e parecidas, vozes de teste separadas (gen.py › HELD)
./venv/bin/python gen.py pos train 4000 11      # e 12; neg train 4000 21 (e 22); pos test 500 31; neg test 500 41
#    vozes naturais do gpt-realtime (Foundry; ~US$ 2): uma sessão por voz, as falas de lines_rt.txt
node rt.mjs <voz> lines_rt.txt data/rt && ./venv/bin/python rt_pack.py     # cedar e shimmer ficam pro teste
#    (sets de negativas feitos antes da correção da lista: neg_texts2.py acha as que diziam "novelo")
# 2. features do jeito do celular (cômodo, ruído, fala de fundo, nível)
./venv/bin/python features.py clips data/gen/pos_train_11.npz data/feat2/pos_train_11.npy pos 2 111   # feat_pos.sh, feat_rt.sh
./venv/bin/python features.py speech data/mlsfull/pt_9h.parquet data/feat2/speech_train.npy 120 7
./venv/bin/python features.py speech data/mlsfull/pt_test.parquet data/feat2/speech_test.npy 150 8
# 3. treino e números (recall nas vozes de fora, alarmes falsos por hora de fala de verdade)
./venv/bin/python train.py out/clf.npz 12000
./venv/bin/python stream_test.py out/clf.npz data/gen/pos_test_31.npz 30 5 --neg data/gen/neg_test_41.npz
./venv/bin/python eval_real.py out/clf.npz data/mls/novelo data/mls/novela
# 4. o arquivo do app e a fixture do teste
./venv/bin/python oww_ref.py export out/clf.npz ../../app/src/main/assets/wake.bin
./venv/bin/python fixture.py out/clf.npz <um.wav> ../../app/src/test/resources/wake <nome>
```

Rode cada passo pesado num escopo com memória limitada (`systemd-run --scope -p MemoryMax=3G …`): o VPS também
roda a produção. `gen.py` carrega no máximo 2 vozes por vez (cada uma ~200 MB).

## Números da versão no ar

Ver `RESULT.md` (o limiar escolhido está em `WakeService.THRESHOLD`/`PATIENCE`). O que aprendi errando:
um "Novelo" afogado em fala de fundo ensina que fala é "Novelo" (positivos só 6–30 dB acima do fundo); a lista
de parecidas nunca pode conter a própria palavra; rede pequena com dropout e o começo da janela trocado por
outro áudio (a palavra está no fim) — a primeira rodada decorava o treino.
