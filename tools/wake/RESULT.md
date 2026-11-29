# O detector no ar (1.85.2, 2026-11-29)

`novelo_1500.onnx` (livekit-wakeword “standard”, condicionado a “Novelo”, 1500 passos de ajuste, calibrado) →
`app/src/main/assets/wake/novelo.onnx`. No app: nota ≥ **0,6** em **2** blocos seguidos de 80 ms abre a conversa
na hora, sem conferir nada (nada sai do celular antes disso). A 1.85.1 usava 0,7 e um portão de silêncio que cortava o
começo da palavra (abaixo).

## Dados do treino (`build_data.py`)

- Positivos: 10.060 “Novelo” (3,7 h): vozes Piper + 8 vozes do gpt-realtime (pesando 10×).
- Parecidas (negativas): 8.764 (2,5 h): novela, modelo, cabelo, Nobel, nove, Marcelo… (Piper + gpt-realtime).
- Fala do dia a dia: 699 frases em português (3 h, leitores do MLS que não estão nos testes).
- O treino do livekit-wakeword junta fala de fundo (LibriSpeech, FLEURS, Common Voice), ruído (MUSAN, DNS), cômodos
  (MIT RIR), “festa” em 25% dos exemplos, e calibra a nota (0,5 ≈ 0,5 alarme falso/h no conjunto deles).
- Perda: 0,32 (passo 75) → 0,032 (passo 1500); ~1 h 40 em 2 vCPUs.

## Testes, nada disso visto no treino

- **Dias simulados** (`eval_stream.py`/`eval_fine.py`): “Novelo” de vozes de fora (2 vozes naturais do gpt-realtime,
  cedar e shimmer; e vozes Piper inteiras) baixinho a alto (−26 a −6 dBFS), 40% com eco de cômodo, no meio de fala
  em português de outros leitores (−40 a −18 dBFS) e ruído; uma palavra parecida 2–3 s depois de cada “Novelo”.
  3 dias com vozes naturais (75 min) + 1 com Piper (25 min).
- **Fala contínua**: 150 min de outros leitores do MLS (conjunto de teste), sem “Novelo”.

| regra | acerto, vozes naturais | acerto, Piper | parecidas que disparam | disparos sozinhos (75 min de dias + 150 min de fala) |
|---|---|---|---|---|
| 0,5 em 2 blocos | 0,98 | 0,94 | 14/144 | 4 |
| **0,6 em 2 blocos (1.85.2)** | **0,96** | 0,88 | **6/144** | **1** |
| 0,65 em 2 blocos | 0,93 | 0,85 | 3/144 | 1 |
| 0,7 em 2 blocos (1.85.1) | 0,87 | 0,78 | 3/144 | 0 |
| 0,75 em 2 blocos | 0,83 | 0,71 | 1/144 | 0 |
| 0,7 em 3 blocos | 0,86 | 0,75 | 2/144 | 0 |

(`sweep.py`; um “Novelo” conta se dispara de 0,5 s antes a 1 s depois do fim da palavra.) Os poucos disparos
sozinhos a 0,6–0,65 foram em frases lidas em português com a nota parada em 0,5–0,7 por um tempo; com 0,7 em 2 blocos
nenhum. Na fala contínua sozinha a nota mais alta em 150 min foi 0,46. (Escolhido na 1.85.2: 0,6 — ver abaixo.)

O dia simulado é de propósito difícil (o “Novelo” às vezes mais baixo que a conversa de fundo); falado pro celular
num cômodo normal o acerto deve ser maior. A 1.85.0 (openWakeWord + conferência no servidor) acertava ~80% e
disparava ~36 vezes por hora de fala contínua (cada uma uma conferência paga, ~US$ 0,0001).

## No celular

- ONNX Runtime 1.32 (o mesmo do Python): `WakeOnnxTest` dá as notas do Python sem diferença, ~2 ms por bloco de 80 ms
  num núcleo de PC (um celular médio: alguns ms).
- Silêncio não custa nada: depois de 2 s de silêncio (RMS < 26/32768, ~ −62 dBFS) o modelo para de rodar; o primeiro
  som o acorda do estado de “2 s de silêncio” (o mesmo de onde todo exemplo do treino parte), e o “Novelo” dá a mesma
  nota (teste `silenceStaysQuietAndCostsNothingAndAVoiceAfterItIsHeardTheSame`).

## O que deu errado no celular (1.85.1 → 1.85.2)

O Miguel teve que dizer “Novelo” várias vezes pra pegar uma. Nos testes o detector ia bem; a diferença estava no app:

- **O portão de silêncio cortava o começo da palavra.** O microfone VOICE_RECOGNITION do Android vem sem ganho
  automático: “Novelo” dito a meio metro, um metro, chega baixinho (pico ~ −50 dBFS). Num cômodo quieto o modelo
  dormia, e só acordava num bloco acima de uma linha fixa (RMS 26, ~ −62 dBFS) — o “No-” ficava embaixo dela
  (`gate_check.py`, vozes naturais de fora após 3 s de cômodo quieto):

  | pico da voz | sem portão ≥0,7 | portão da 1.85.1 ≥0,7 | portão da 1.85.2 ≥0,7 / ≥0,6 |
  |---|---|---|---|
  | −55 dBFS | — | — | 0,69 / 0,78 |
  | −50 dBFS | 0,90 | **0,55** | 0,94 / 0,98 |
  | −45 dBFS | 0,98 | 0,90 | 0,92 / 0,96 |
  | −40 dBFS | 0,98 | 0,92 | 0,96 / 1,00 |

  O de agora (`gate2_check.py`, `WakeOnnx`) segue o ruído do próprio cômodo (quieto = abaixo de 2× o ruído, e de
  RMS 26) e, ao acordar, dá ao modelo os 4 blocos (~0,3 s) que pulou. Ainda dorme: num minuto de cômodo a −80…−65
  dBFS o modelo roda 25 de 750 blocos; num cômodo barulhento (−58 dBFS) não dorme.
- **O volume em si não atrapalha** (`level_check.py`): sem o portão, de −50 a −10 dBFS de pico o acerto a 0,7 fica
  em 0,86–1,00; um ganho automático antes do modelo não mudou nada.
- **O limiar desceu pra 0,6**: na mistura difícil (dias simulados) acerta 0,96 das vozes naturais (0,87 com 0,7);
  custa 6/144 parecidas e 1 disparo sozinho em 3¾ h de fala e ruído (uma conversa que fecha sozinha em ~6 s,
  ~US$ 0,005).
- **Um segundo ouvido no celular foi testado e não entrou** (`verify_eval.py`, `verify2.py`, `clean_check.py`): o
  Vosk (vosk-model-small-pt-0.3, 31 MB, com gramática “novelo” contra novela/modelo/cabelo/Nobel) dizia não a quase
  tudo que não era “Novelo” (de 111 disparos a 0,2 em 150 min de fala, deixou 1), mas também só aceitava ~65% dos
  “Novelo” de verdade, mesmo num cômodo quieto. Com “nove”/“velho” na gramática ele ouvia “nove velho”.

## O que fica pra melhorar

- Gravações de gente de verdade dizendo “Novelo” (o treino é todo sintético): é o que mais faria diferença.
- Mais passos de treino subiram muito o acerto (20 passos: 45% a 0,5; 1500: 98%); mais passos ou mais vozes naturais
  podem deixar subir o limiar sem perder acerto.
