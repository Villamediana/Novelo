# A palavra “Novelo” (comando de voz)

Como o detector do app (`app/src/main/java/com/villamediana/novelo/wake/WakeOnnx.kt`, modelo em
`app/src/main/assets/wake/novelo.onnx`) foi feito, e como refazer.

## O que é (1.85.1)

[livekit-wakeword](https://github.com/livekit/livekit-wakeword) (Apache 2.0): um encoder pré-treinado pra palavras de
ativação, condicionado ao texto “Novelo” e ajustado (as 2 últimas camadas e a cabeça) com as nossas falas. Sai um ONNX
com estado (80 ms por passo) calibrado pra nota 0,5 ≈ 0,5 alarme falso por hora. O app dispara com 0,6 em 2 blocos
seguidos (escolhido em `RESULT.md`) e já abre a conversa, sem conferir nada.

A 1.85.0 tinha o openWakeWord em Kotlin + uma conferência pela transcrição do servidor; o benchmark do livekit-wakeword
(89% a 0,5 alarme/h contra 46% do openWakeWord) e os nossos números (RESULT.md) fizeram trocar.

## Os passos (CPU, 2 vCPUs: ~2 h de treino)

```bash
python3 -m venv lk-venv && ./lk-venv/bin/pip install torch torchaudio --index-url https://download.pytorch.org/whl/cpu
git clone https://github.com/livekit/livekit-wakeword && ./lk-venv/bin/pip install -e "livekit-wakeword[train]"

# 1. as falas (sem o TTS pago do LiveKit: as nossas)
python gen.py pos train 4000 11 …             # Piper: "Novelo" e parecidas, vozes de teste separadas (gen.py › HELD)
node rt.mjs <voz> lines_rt.txt data/rt && python rt_pack.py   # 10 vozes do gpt-realtime (Foundry, ~US$ 2)
# 2. no cache de clipes do livekit-wakeword (positive / adversarial / speech)
./lk-venv/bin/python build_data.py
# 3. treino, calibração, export (o treino baixa ~4 GB de ruído/cômodos e lê fala de fundo do Hugging Face)
systemd-run --scope -p MemoryMax=5G ./lk-venv/bin/python train_novelo.py 1500 novelo.onnx 0
# 4. o dia simulado com vozes de fora; depois as notas guardadas (3 dias + 150 min de fala) e os limiares, finos
./lk-venv/bin/python eval_stream.py novelo.onnx 25
./lk-venv/bin/python eval_fine.py novelo.onnx days days.npz & ./lk-venv/bin/python eval_fine.py novelo.onnx speech speech.npz; wait
./lk-venv/bin/python sweep.py days.npz speech.npz        # → WakeService.THRESHOLD / PATIENCE
# 5. no app, e a fixture do teste
cp novelo.onnx ../../app/src/main/assets/wake/novelo.onnx
./lk-venv/bin/python fixture_onnx.py novelo.onnx ../../app/src/test/resources/wake/novelo_real.wav ../../app/src/test/resources/wake/novelo_real.json
```

`train_novelo.py` roda sem processos de dados (`workers=0`): cada um carregaria sua cópia do ruído (~3 GB). O VPS
também roda a produção: treino sempre num escopo com memória limitada, e nada pesado ao lado (dobra o tempo).

## Números

`RESULT.md`. Gravações de gente de verdade dizendo “Novelo” são o que mais melhoraria.
