# O detector no ar (1.85.0, 2026-11-29)

`out/clf.npz` (rodada 4) → `app/src/main/assets/wake.bin`. No app: nota ≥ **0,7** em **2** blocos seguidos de 80 ms
dispara; aí ~1,4 s em volta vão pro "hear" do servidor com a dica "Novelo." (`WakeCheck`) e só "Novelo" na
transcrição abre a conversa ("novela" não).

## Dados

- Positivos: 8.000 "Novelo" das vozes Piper (×2 aumentos) + 206 de 8 vozes do gpt-realtime (×12).
- Negativos: 7.784 parecidas (Piper) + 196 (gpt-realtime), 5 h de fala real em português (MLS), 651 mil janelas
  do ACAV100M (fala, música, ruído).
- Teste, nunca vistos no treino: vozes Piper inteiras (`pos_test_31`), 2 vozes do gpt-realtime (cedar, shimmer:
  `pos_test_rt`), 2,3 h de fala de outros leitores do MLS, 11 h do conjunto de validação do openWakeWord.

## Janela a janela (train.py)

| limiar | acerto, Piper de fora | acerto, vozes naturais de fora | disparos/h, fala contínua | disparos/h, ACAV |
|---|---|---|---|---|
| 0,5 | 0,84 | 0,87 | 49,7 | 112 |
| 0,7 | 0,81 | 0,85 | 35,1 | 78 |
| 0,9 | 0,76 | 0,81 | 17,6 | 40 |
| 0,99 | 0,66 | 0,69 | 3,4 | 7,5 |

## O dia simulado (stream_test.py: vozes naturais de fora no meio de fala e ruído, 25 min)

| | acerto | atraso | disparos/h (fala de fundo e parecidas) |
|---|---|---|---|
| 1 bloco ≥ 0,7 | 0,86 | 0,04 s | 77 |
| **2 blocos ≥ 0,7** | **0,88** | 0,12 s | **36** |
| 2 blocos ≥ 0,9 | 0,86 | 0,13 s | 29 |

## O segundo ouvido (gpt-4o-mini-transcribe com a dica "Novelo.", ~1,4 s)

| | aceitos |
|---|---|
| vozes naturais de fora dizendo "Novelo" | 44/49 (90%) |
| vozes Piper dizendo "Novelo" | 27/40 |
| parecidas (novela, modelo, Nobel…) | 2/48 ("Nobel") |

Então: ~80% dos "Novelo" de vozes naturais abrem a conversa na primeira; os disparos falsos custam uma olhada do
servidor (~US$ 0,0001) e quase nunca viram conversa.

## O que fica pra melhorar

- Gravações de gente de verdade dizendo "Novelo" (o treino é todo sintético): é o que mais faria diferença.
- Leitura rápida no meio de frase (audiobook) quase não dispara — de propósito: o comando é a palavra dita pra ele.
