# Novelo · arquitetura

## O caminho de um pensamento

```
Orb (segurar / tocar / arrastar pra cima)
  → Recorder (AudioRecord 16 kHz mono → WAV; nível 0..1 a cada 20 ms)   MicService segura com a tela apagada
  → Capture (banco: recorded)
  → Mind.process (fila, um por vez)
      Ears.transcribe     Hearing: sempre LFM3-Omni no celular (pedaços ≤ 28 s), quem quer que pense
      Recall.search       palavras sem acento (raras pesam mais) + um salto no grafo (tópicos em comum, links)
      Brain.context       AGORA · item em foco (check-in) · últimas coisas guardadas · tarefas abertas · lembranças · a fala
      Thinker.answer      sempre pela internet: Inteligência do Novelo (o servidor do Novelo escolhe o modelo;
                          a foto vai como o que foi visto nela) ou a API dela (/chat/completions,
                          json_object, foto a 768 px). O mesmo prompt nos dois.
      Brain.parse → Plan  reply · create[] · update[] · search[] · period{from,to} · show[]
        se só procura: Recall com os termos e/ou os itens daqueles dias (guardado, feito ou vence),
        e outra chamada com os resultados; até 2 procuras, somando o que achou
      Keeper.apply        cria/atualiza entries (notícia nova entra no texto do item), tópicos (entities/entry_topics), links; progress só guarda mudança de status
      Reminders.sync      AlarmManager exato (USE_EXACT_ALARM), religado no boot/atualização
  → MindState.Answer (resposta + cartões do que foi criado/mudado/mostrado)
  (enquanto isso o botão está livre: o que vai e o que espera aparece na fila embaixo dele)
```

Nada se perde: sem rede ou sem Ajustes, a captura fica `recorded`/`failed` com o áudio, e volta à
fila quando o app abre, quando os Ajustes mudam, quando a rede volta ou pelo ↻ da linha dela (ver "A fila").
O áudio é apagado depois que a captura vai até o fim.

O modelo do celular recebe a vez dele já com `<think></think>` (é o que o template do LFM3 escreve com o pensar
desligado; sem isso ele escrevia sozinho no começo de cada trecho) e qualquer bloco de pensar que sobre é tirado
(`LocalEngine.clean`). Ouvir começa enquanto ela ainda fala (1.21): a cada 1,5 s o `Mind` vê se já há um trecho
inteiro gravado (`Pieces.nextWhole`) e o Omni o transcreve na hora (`Ears.ahead`); quando ela para, falta só o
último trecho (até 28 s), e a tela já mostra o que estava pronto. O corte é sempre o mesmo (`Pieces.cut`): até
28 s, no meio da pausa mais longa dos últimos 10 s antes do limite (fim de frase, respiração; ≥ 120 ms abaixo de
~13 dB da voz), senão no instante mais quieto — cada corte só depende dos 28 s depois do começo do trecho, então
o que foi ouvido durante a fala é exatamente o trecho que a gravação inteira teria. O `heardBy` marca a regra do
corte (`local:28p`): trecho ouvido com outro corte recomeça. Ouvir guarda cada trecho pronto na captura (`heard`, `heardPieces`, `heardBy`): se o app cai,
continua do trecho seguinte; `tries` conta execuções que nunca terminaram e, a partir de 3, a captura só volta à mão
(nada de cair em loop ao abrir). O modelo carrega enquanto ela ainda fala (`warm`), o motor usa só os núcleos rápidos
(≥ 70 % da frequência máxima do mais rápido) e a API é pedida com `reasoning_effort: low` (sem ele, se o servidor recusar).
Enquanto ouve, a tela mostra o fim do que já foi transcrito.
Gramática barata: a cada passo o motor pega o token de maior logit e confere só ele na gramática; só quando não
cabe a gramática corre o vocabulário todo (~125k no LFM3). Correr tudo a cada passo deixava o organizar no celular
em minutos. O prompt pede pra deixar de fora campos vazios/null (menos tokens a gerar).
Enquanto organiza, a tela tem um "parar": solta o modelo (cancel nativo) ou o pedido (OkHttp com tag), cancela o
trabalho e a fila segue na hora; a captura fica `stopped` (com o texto), só volta por "Tentar de novo" ou pelo
"esperando · tentar agora". Qualquer falha (até `Error` do motor) termina na tela, nunca num "Organizando…" eterno.
Se a API recusa o pedido (400/415/422), `Thinking` tenta de novo sem a imagem e depois sem
`response_format`. Lembrete que venceu com o celular desligado toca quando ele liga; tarefa feita
perde o lembrete.

## Comando de voz: “Novelo” com o celular bloqueado (1.85.0, 2026-11-29)

Pedido do Miguel: com o celular bloqueado ou o app fechado, dizer “Novelo” e pedir — “Novelo, lembra de comprar o
bico da mamadeira” — com fones e o celular longe; ele entende quando ela terminou (sem cortar), faz pelo caminho
normal, responde por voz no idioma do app e desliga sozinho. Quem conversa é o **GPT-Live** (`gpt-live-1` na Foundry),
pelo servidor do Novelo; cobrado por segundo de conversa (silêncio também), então tudo é feito pra ela durar pouco.

- **A palavra, no celular** (`wake/WakeOnnx.kt`, 1.85.1): nada sai do celular antes do “Novelo”, e nada confere
  depois — ouviu, é a conversa (pedido do Miguel: “falo Novelo e ele já fala oi”). O modelo é do
  [livekit-wakeword](https://github.com/livekit/livekit-wakeword) (Apache 2.0): um encoder pré-treinado pra palavras de
  ativação, condicionado ao texto “Novelo” e ajustado com as nossas falas (`tools/wake`); um ONNX só, com estado, que a
  cada 80 ms (1280 amostras a 16 kHz) dá uma nota calibrada (0,5 ≈ meio alarme falso por hora). Roda no ONNX Runtime
  do Android (`assets/wake/novelo.onnx`, KleidiAI desligado como no cliente deles); dispara com nota ≥ 0,6 em 2 blocos
  seguidos (1.85.2): 96% dos “Novelo” de vozes naturais mesmo baixinhos no meio de conversa, ~1 disparo sozinho em
  4 h de fala e ruído. Num cômodo quieto o modelo dorme (2 s perto do ruído do próprio cômodo); o primeiro som o
  acorda e ele ouve antes os ~0,3 s que pulou — na 1.85.1 a linha era fixa e cortava o começo do “Novelo” dito a
  uma distância normal (o microfone VOICE_RECOGNITION não tem ganho automático): 55% em vez de 90%.
  A 1.85.0 usava o openWakeWord em Kotlin + uma conferência no servidor (`WakeCheck`): saíram.
- **O treino** (`tools/wake`, LEIA-ME lá): “Novelo” em 19 vozes Piper e 8 vozes do gpt-realtime, parecidas como
  negativas (novela, modelo, cabelo, nove, Marcelo…), frases em português; o treino deles junta fala de fundo (LibriSpeech,
  FLEURS, Common Voice), ruído (MUSAN, DNS), cômodos (MIT RIR) e calibra. Números: `tools/wake/RESULT.md`.
- **O serviço** (`wake/WakeService.kt`, primeiro plano, tipo microfone): fica com o microfone (VOICE_RECOGNITION,
  16 kHz) e a notificação quieta “Diga “Novelo”” (com Desligar). Para quando o botão do app grava (`MicService.recording`)
  e numa ligação. O Android só deixa um serviço de microfone começar com o app na tela: ele começa pelo app
  (`NoveloActivity.onStart` → `WakeService.sync`) e por Ajustes; depois de reiniciar o celular (ou do Android
  pará-lo), uma notificação pede um toque pra voltar. Pede uma vez pra sair da economia de bateria (senão o Android
  corta a rede com o celular dormindo).
- **A conversa** (`wake/LiveCall.kt`, regras em ordem num canal só; `wake/LiveSocket.kt` pelo OkHttp): ouviu → uma
  vibração curta → WebSocket assinado em `/v1/live` (protocolo no `docs/PROTOCOLO.md` › 8 do novelo-server) →
  `start` com as instruções do app (`wake/VoicePrompt.kt`: um texto fixo, igual em toda conversa, com o idioma do app como única variável, no fim) → `novelo.ready` (~0,9 s). Se ela parou depois do “Novelo”, o “Oi” toca na hora do próprio celular (a voz do GPT-Live gravada uma vez, `assets/wake/oi-<idioma>.pcm`: a sessão leva ~1 s pra abrir e mais ~1 s pra falar) — é como ela sabe que já pode falar com o celular longe (saiu na 1.85.3 e voltou na 1.85.4 por isso); se ela continuou falando (pedido num fôlego só), nada de “Oi”: o que o microfone ouviu desde a palavra vai de uma vez quando abre. O GPT-Live decide quando ela
  terminou e **delega** (`session.delegation.created`); o app junta o que ela disse desde a última delegação (a
  transcrição do próprio GPT-Live, sem o “Novelo”) e manda pro `Mind.spoken` — uma captura `voice` com o texto,
  pela fila normal, então a resposta e “O que você disse” aparecem no app como sempre — e devolve **dados**, não uma
  frase pronta (`wake/VoiceData.kt`, 1.85.2, pedido do Miguel: “o modelo devolve os dados, o GPT-Live interpreta e
  fala”): o pedido entendido, a resposta do app, o que ele fez e os itens que respondem — o que a tela mostra como
  cartões embaixo da resposta, com dias, horários e etapas (as mesmas linhas que o modelo vê, sem números nem
  códigos) — como `session.commentary.append`; o GPT-Live conta com as palavras dele. Até a 1.85.1 ia só a frase
  da resposta (“Aqui estão suas tarefas de hoje”), e a voz não dizia quais. **Idioma e tamanho** (1.85.5, pedido do
  Miguel: “una regla fija… el idioma setado de la aplicación… bien corto”): ele fala sempre no **idioma do app**
  (`Lang.current`, passado como variável no fim das instruções e numa linha curta no topo de cada dado), mesmo que
  ela fale outro, e responde bem curto (uma frase, no máximo duas). Até a 1.85.4 ele seguia o idioma de quem falava,
  com a regra repetida no começo, no fim e em cada dado, e ainda se confundia. O texto fixo na frente e a variável
  no fim deixam o começo das instruções sempre igual (o que o cache de prompt reaproveita); o Mind já vai com
  `prompt_cache_key` pelo servidor. **Interromper** (1.85.5): o GPT-Live é full duplex — ouve enquanto fala e para
  sozinho quando ela fala por cima (a documentação não tem evento de interrupção: é o modelo que decide). Pra isso
  ele precisa ouvir o microfone o tempo todo: até a 1.85.4, sem fones, o microfone ia como silêncio enquanto ele
  falava (pra voz dele não voltar pra ele), e por isso ela não conseguia interromper. Agora, sem fones, a conversa
  vira uma chamada no alto-falante pro Android (`MODE_IN_COMMUNICATION`, `setCommunicationDevice` no alto-falante,
  a voz dele como `USAGE_VOICE_COMMUNICATION`) e o microfone troca pro da chamada (`VOICE_COMMUNICATION` +
  `AcousticEchoCanceler` quando existe): o cancelador de eco do celular tira a voz dele, e o microfone vai sempre.
  A troca de microfone leva ~0,1 s logo depois do “Novelo”; o “Oi” do celular, enquanto a sessão abre, ainda vai
  como silêncio. Num celular onde o modo de chamada ou o alto-falante não pegam, fica como antes (silêncio enquanto
  ele fala). Com fones nada muda (o microfone já ia sempre). Desliga sozinho: 2,5 s de silêncio depois do
  resultado, 4 s numa conversa sem pedido, 6 s depois de um “Oi” sem resposta; o Mind tem 40 s; o servidor corta
  em 150 s. Duas vibrações curtas no fim; uma longa e uma notificação quando não deu (sem internet, limite do dia).
  “Novelo” de novo durante a conversa é a mesma conversa.
- **Custo** (testado no GPT-Live de verdade, `novelo-server/test/live-e2e.mjs`): “Oi” → pedido → resultado → fim
  em ~12–13 s ≈ US$ 0,01; pedido num fôlego ~12 s; “Oi” sem resposta ~7 s. O servidor conta cada sessão pelos
  segundos do GPT-Live × o preço por minuto da rota (painel › Inteligência › Ao vivo, US$ 0,05) e o painel mostra
  conversas, minutos e custo junto com o resto.
- **Ajustes › Comando de voz** (`ui/settings/VoiceSection.kt`): “Ouvir “Novelo””. Só aparece com o servidor do Novelo
  atendendo. (“Conversar agora”, uma conversa sem a palavra, saiu na 1.85.3: só a palavra abre a conversa.)
- Testes: `WakeOnnxTest` (o modelo do app pelo código do app dá as notas do cliente Python do livekit-wakeword, numa voz
  de fora dizendo “Novelo”; silêncio fica quieto), `LiveCallTest` (o “Oi” só depois da pausa, o pedido pro Mind, o resultado, desligar no silêncio, interromper com o cancelador de eco/fones, silêncio sem ele,
  o Mind que demora, recusa do servidor, dois pedidos numa conversa), `VoicePromptTest` (texto fixo, idioma do app no fim), `VoiceDataTest`.

## Amigos e o que se compartilha (1.84.0, 2026-11-23)

Pedido do Miguel: amigos como no FreeSong, mas por **link** (copiado, a outra pessoa abre e viram amigos; cada
um encerra quando quiser), pouco texto e mais botões; e entre amigos compartilhar notas, diários e tarefas,
**escrevendo ao mesmo tempo**, vendo quem está na página e onde está o cursor. Protocolo e cifra no
`docs/AMIGOS.md` do novelo-server; o servidor só guarda o que não lê (ids opacos e bytes cifrados aqui).

- **Amigos** (`social/Friends.kt`, Ajustes › Amigos = `ui/friends/FriendsSection`): o nome dela (como os
  amigos a veem; a cor é a do acento dela), **Convidar** (o link é copiado e o compartilhar do Android abre),
  os amigos (um toque pergunta uma vez "Encerrar a amizade com…") e os convites abertos (× desfaz). O link
  `https://novelo…/web/amigo#<código>.<segredo>` abre no app (App Link) → `Ask.Friend` → `InviteSheet` por
  cima do que estiver aberto: a bola com a inicial, o nome, **Aceitar** (e o nome dela, se nunca disse). Sem o
  app, o site diz pra baixar. Cifra: `social/FriendCrypto.kt` (ECDH P-256 + o segredo do link; o cartão diz
  a própria chave, então o servidor não se passa por ninguém). Chaves e segredos selados pelo keystore
  (`Sealer`); tabelas `friends`, `friend_invites`, `shared` (banco v21, AutoMigration; fora do backup e da
  sincronização com o computador).
- **Compartilhar** (⋮ do item › "Compartilhar com amigos" → `ShareSheet`: os amigos com um toque cada,
  "Pronto"; quem compartilhou vê quem está e pode "Parar de compartilhar"; quem recebeu tem "Sair do
  compartilhado"). O outro recebe a entrada na biblioteca dele (o mesmo tipo), com as marquinhas de quem está
  nos cartões (`LocalShared`, `SharedMarks`) e no alto da página (`PeopleBar`; quem está na página agora com
  o anel que respira e "Ana · aqui").
- **Escrever junto** (`social/Crdt.kt`, `SharedDoc`): letras com ids que não mudam (RGA, Lamport + site),
  etapas do mesmo jeito, o resto o último escrito — o mesmo em todo celular, qualquer que seja a ordem; ver o
  fuzz do `SharedDocTest`. Na página (`social/Live.kt`, `ui/entry/LiveCursors.kt`): cada letra vira mudança
  na hora (o doc vive na thread principal, então o que ela digita e o que chega nunca se cruzam), sai 250 ms
  depois; o que os outros fazem entra sem mexer no cursor dela (guardado como "depois desta letra"); o cursor
  de cada um aparece como uma linha na cor dele com o nome numa etiqueta, a seleção lavada na cor.
- **Tudo o mais também vale** (`social/Shares.kt`): o que muda a entrada por qualquer caminho (o modelo
  juntando notícia, ✓ no Hoje, o calendário, o computador) vira mudança comparando com o que foi escrito nela
  da última vez (`Shared.base`, com os ids das letras — o que chegou no meio não se perde). Compartilhados:
  tipo, título, texto, etapas, feita, prazo e os pontos. **De cada um**: lembrete, repetição, alarme,
  categoria, sensível, ordem.
- **Quando**: com o app aberto, uma espera longa no servidor (`SocialSync`, `GET /v1/social`) e, na página,
  outra só daquele doc (mudanças e quem se mexeu); fora, a cada 15 min (`SocialWorker`); mudou aqui sem rede,
  vai quando ela voltar. Nada roda pra quem não tem amigo nem convite.
- **O diário de um amigo é dele**: nunca é o diário do dia dela (`Brain.todaysDiary` no `Mind`, o `Keeper`, a
  foto do dia, `joinDayDiaries` deixam de fora `SocialDao.fromFriends`).
- Fim: amizade encerrada, dono que para ou apaga, o último que sai — a entrada fica com cada um, só não é
  mais compartilhada. Fotos e arquivos ainda não vão (só o texto).
- Testes: `SharedDocTest` (convergência com 3 celulares ao acaso, cursor, retrato), `FriendsTest` (dois
  celulares no novelo-server de verdade: convite, cartão forjado, compartilhar, escrever junto, presença,
  encerrar), `FriendsScreensTest` (prints `110`–`113`).

## Calendário e o novelo vivo (1.84.0, 2026-11-23)

Pedidos do Miguel: um calendário a partir do Hoje, "pra enxergar as tarefas que têm data", nativo, bonito e
sempre atualizado; e o botão parado ter uma animação leve ("os aros girando"), sutil pra não tirar o foco.

- **Calendário** (`ui/calendar/CalendarScreen`, `Screen.Calendar`): o ícone de calendário no alto do Hoje abre o
  mês. A grade (6 semanas, a semana começa no dia do idioma) desliza de lado (`HorizontalPager`, ±10 anos); hoje
  tem a costura tracejada, o dia escolhido é a bola no acento; embaixo do número, até 3 pontinhos (atrasada em
  `Danger`, aberta no acento, feita só o anel). Embaixo da grade, as tarefas do dia escolhido (o dia inteiro
  primeiro, depois por hora, a hora à esquerda só quando o dia tem alguma), pra marcar ou abrir; o cartão não
  repete o dia (`EntryCard(dayShown)`). "Hoje" volta pra hoje; o `+` faz uma tarefa já com aquele dia. Tudo vem do
  `library.all()` (muda sozinho) e o "hoje" segue o relógio.
- **O que cai em cada dia** (`ui/calendar/Agenda`, puro): a tarefa no dia do prazo (com a hora quando tem), no dia
  do lembrete quando é outro (marcado como lembrete), no dia em que foi posta no Hoje à mão; a que se repete em
  cada uma das vezes dela (as puladas não, cada uma marcada por si — o toque marca aquela vez). Atrasada: aberta
  com o dia passado, ou a hora passada há mais de 2 h (como no Hoje). Sem dia nenhum, não aparece.
- **O novelo vivo** (`Orb`, `rememberIdleMotion`): parado, a costura gira devagar (uma volta a cada 48 s), o fio de
  fora respira (7 s) e as linhas do novelo balançam ±3,5° (11 s). Começa do desenho parado (a abertura pousa nele
  sem pulo), some ao toque e volta devagar; ~30 quadros por segundo e só redesenha o botão. Com "remover
  animações" do Android, nada se mexe. Usa `withInfiniteAnimationFrameNanos`: nos testes (que esperam a tela
  parar) ela não roda.
- Testes: `AgendaTest`, `CalendarScreenTest` (prints `100`–`102`), `IdleMotionTest`.

## Hoje que olha adiante, "Vale adiantar" e "Hoje" à mão (1.83.0, 2026-11-22)

Pedidos do Miguel depois da 1.82.0: o Hoje mostrar também os próximos dias e apontar o que vale adiantar (o que,
sem data, pode travar algo que tem data), de um jeito leve e econômico; a lista da resposta trazer só o que
importa; um botão pra pôr uma tarefa no Hoje; "o que você disse" só quando algo foi feito; as costuras.

- **Próximos dias** (`sectionsFor`, `UPCOMING_DAYS` = 3): o que vence ou lembra de amanhã a daqui a 3 dias, o mais
  perto primeiro; não a que se repete (estaria todo dia). Fica antes de "Feitas hoje"; uma em andamento que está aí
  não repete em "Em andamento". O mesmo em `sections.js` (`WebParityTest`: o Hoje de agora e o de um dia antes).
- **Vale adiantar** (`mind/Advice.kt`, `Advisor`; `ui/library/Advice.kt`): no topo do Hoje, até 3 dicas do modelo
  que pensa — a tarefa ou uma etapa dela (com as palavras dela) e o porquê em poucas palavras — **só do que ainda
  não está no Hoje** (`Advisor.inHoje`: atrasadas, de hoje, em andamento, dos próximos dias, "No Hoje" e as que se
  repetem não vão pro modelo, e a tela filtra de novo). Ele vê o idioma, as tarefas fora do Hoje (`Brain.line`) e o
  momento **por último** (o começo do pedido é sempre igual: o cache do servidor reaproveita). Sem nada fora do
  Hoje, nada é perguntado. Econômico: pergunta quando o Hoje abre e o
  dia ainda não tem resposta; de novo só se as tarefas mudaram, 3 h depois da última, até 3 vezes por dia; a
  tentativa conta antes de ir (uma falha não vira uma chamada a cada abertura). Sem rede ou sem inteligência
  pronta: nada. Marcar ali marca a etapa (ou a tarefa); × oculta uma, "Ocultar por hoje" todas — até amanhã. Ajustes
  › Abas › "Sugestões no Hoje" desliga (`advice`). Guardado em SharedPreferences `advice` (o dia, a marca das
  tarefas, as dicas, as ocultas).
- **"Hoje" à mão** (`entries.myDay`, banco v20): a tarefa vai pro Hoje deste dia ("Ao longo do dia", e conta no
  número do Hoje) **sem mudar o prazo**; no dia seguinte só não está mais (não atrasa). Chip "Hoje"/"No Hoje"
  (`MyDayChip`) na lista da resposta e na página da tarefa (só pra quem não está no Hoje pelas datas). O modelo usa
  `"today": true/false` (`create`/`update`) — o "organiza meu dia" da 1.82 mudava o `due` pra hoje, o que tirava
  a data de verdade (um aniversário em dezembro virava "hoje"). A linha do contexto diz `· no Hoje`.
- **1.83.2 — a tarefa não é obrigatória** (Miguel: perguntando o que adiantar, não precisa vir o título de cada
  tarefa quando o que importa são as etapas): `show` é uma lista na ordem do modelo (`ShowRefs`, `ShowRef`) de itens
  inteiros (`12`) ou de etapas sozinhas (`{"id": 12, "step": "…"}`, ou `"steps": […]`); o modelo escolhe o que
  responde melhor, nada fixo no código. Na Home a etapa sozinha é uma linha com o círculo dela e a tarefa pequena
  embaixo (`StepAlone`); uma etapa de uma tarefa também mostrada inteira vai embaixo dela. Guardado em
  `captures.shownSteps` como `{"refs": […], "steps": {…}}` (o formato da 1.83 ainda é lido). Saiu a regra da 1.83.1
  de mostrar 3 etapas quando o modelo não escolhia nenhuma. O Web lê os ids do `show` do mesmo jeito (`showIds`).
- **1.83.1 — nem tudo, nem pouco** (Miguel: a 1.83.0 cortou demais; uma etapa de encomenda de algo com data ficou
  de fora): o prompt pede todas as que respondem e só elas, sem cortar pra lista ficar curta; perguntando o que fazer
  ou adiantar, as etapas sem data de algo com data que pedem antecedência (encomendar, reservar, comprar, agendar) vêm
  entre as primeiras, mesmo com a data a semanas — o mesmo no "Vale adiantar". (Sem `show_steps` a lista mostrava as
  3 próximas etapas abertas; saiu na 1.83.2.)
- **Lista da resposta mais esperta**: o prompt pede poucas tarefas, as que respondem, e em `show_steps`
  (`{"id": ["etapa"]}`, lido de vários jeitos por `StepsShown`) só as etapas que importam; a tarefa sem elas aparece
  sem etapas. Guardado em `captures.shownSteps` (v20) e trazido de volta com a resposta. Os cartões da lista e
  das dicas têm a costura.
- **Resposta**: "o que você disse" só quando algo foi criado ou mudado; o primeiro parágrafo só fica maior quando
  é curto (≤ 100); o prompt pede uma ou duas frases e não supor gênero na reply ("ela" é só o jeito de falar da
  pessoa nas instruções).
- Testes: `AdviceTest`, `TodayTimesTest` (próximos dias, Hoje à mão), `BrainTest` (`show_steps`, `today`),
  `KeeperAndMindTest` (o prazo fica; só as etapas escolhidas, de volta ao abrir), `ScreensTest`
  (`hojeLooksAheadAndPointsToWhatIsWorthDoingSoon`, print `99`; a resposta com a etapa escolhida e o chip),
  `WebParityTest`.

## Salvar sozinho, nada em dobro, respostas pra marcar e mudar o tipo (1.82.0, 2026-11-22)

Pedido do Miguel: salvar e editar sozinho em todo o app (sem botão de salvar nem aviso de "salvo"), uns bugs
(diário duplicado em português e espanhol, tarefas duplicadas, cursor indo pro fim, 9 linhas de fotos na fila)
e respostas da Home melhores (separadas, com as tarefas pra marcar ali e o "organiza meu dia" indo pro Hoje).

- **Salvar sozinho.** Etapa nova: a primeira pausa (600 ms) já cria a etapa, as seguintes reescrevem a mesma;
  Enter fecha e começa a próxima; esvaziada, some; sair do campo ou da página guarda na hora (o `✓` saiu). Etapa
  reescrita salva enquanto escreve. Os gravados da página da tarefa vão no escopo do app (`graph.scope`): sair
  não cancela o que acabou de ser escrito. **Lembrete** (`ReminderSheet`): cada mudança vale na hora (o "Salvar"
  saiu); abrir a folha numa tarefa sem lembrete à frente já põe o sugerido ("Tirar lembrete" tira). **Categoria**:
  nome novo e renomear valem no Enter, ao sair do campo ou ao fechar a folha — nunca letra a letra (meio nome
  podia juntar com outra categoria pra sempre). **Remédio**: a pessoa nova vale também ao sair do campo.
- **Cursor onde o dedo tocou**: tocar no texto de uma etapa abre a edição com o cursor no ponto tocado
  (`TextLayoutResult.getOffsetForPosition`), não no fim; a linha da etapa é chaveada só pela posição, pra
  continuar a mesma enquanto o texto muda.
- **Nada em dobro.** O `Keeper` junta criações iguais da mesma resposta (mesmas palavras, etapas somadas) e uma
  tarefa nova igual a uma aberta (`twinOf`: mesmas palavras, não se repete, sem outro dia/lembrete à frente) é
  aquela, contada de novo (etapas que faltam, texto novo, o dia/lembrete que ela não tinha); outro dia ou outra
  hora é outra tarefa. O `Mind` grava o plano e marca a captura `done` **na mesma transação** (uma parada ou queda
  logo depois nunca grava de novo ao tentar outra vez; o que falha depois não tira o `done`). As mesmas palavras
  escritas de novo em 10 s são um segundo toque, não outra coisa (`SAME_WRITE_MS`); a folha de escrever manda uma
  vez só e não traz o rascunho de volta; o `+` da biblioteca não cria duas.
- **Diário do dia da foto, na língua do app.** Fotos mandadas sozinhas: um diário que o modelo escreva delas vai
  pro diário do dia em que foram tiradas (`Keeper.apply(diaryAt)`), não pra hoje — antes ficava um "hoje" (no
  idioma que o modelo escolhia) ao lado do do dia da foto (com a data em português). O contexto começa com
  `IDIOMA DO APP: …` e o prompt manda escrever no idioma dela e, quando ela não diz nada, no do app; e com só
  fotos, o diário não é criado nem muda.
- **A fila**: fotos que vão juntas são uma linha só ("9 fotos", `Waiting.ids`); descartar ou reenviar a linha vale
  pra todas.
- **Respostas.** O prompt pede a `reply` separada (parágrafos curtos, uma coisa por linha com "- ") e `show` só
  quando os itens são a resposta (ela pede pra ver, listar, o que fazer) — não como fonte. Na Home
  (`ui/home/Answer.kt`): uma frase curta continua grande no meio; mais que isso, parágrafos e tópicos
  (`Reply.blocks`), e os itens de `show` numa lista pra marcar ali mesmo — o círculo marca a tarefa (a que se repete,
  a vez de agora), as etapas aparecem embaixo, cada uma com o seu; tocar no nome abre. Tarefa mudada que também
  está na lista fica só na lista. Resposta com lista ou longa fica 3× mais na tela. **Organizar o dia** ("cria uma
  aí pra eu me organizar"): o modelo põe `due` de hoje nas tarefas e mostra; `ANTES DISSO` agora traz o que a última
  resposta mostrou (`mostrado: #id`), pra "essas" ter a que se referir.
- **A resposta fica** (pedido do Miguel: 30 s era pouco, e voltar ao app com a tela limpa era estranho): resposta
  não some mais sozinha — fica até o × ou até a próxima coisa dita; só um aviso que não pede nada some em 30 s. Com
  o app fechado e aberto de novo, a última resposta volta (`bringBackAnswer`: a de hoje, se ela não fechou; a
  fechada fica em `captures/.answer-closed`).
- **Mudar o tipo** (pedido do Miguel): no ⋮ do item e no ↻ do cartão do que acabou de ser criado, "Isso devia
  ser…" Tarefa · Nota · Diário · Remédio. `Mind.reclassify` faz uma captura de texto com o item escrito
  (`Brain.redoText`: título, texto, etapas, prazo, lembrete) e `captures.redoOf`/`redoAs` (banco v19, AutoMigration;
  o `SCHEMA` do Web também); o contexto diz `ELA ESCOLHEU ONDE ISTO VAI: …`, traz o que ela disse na hora e tira o
  item velho das listas. O que o modelo cria vai pro tipo escolhido seja qual for o `kind` que ele escreva; numa
  transação, o novo toma o lugar do velho (`rehome`: as fotos e arquivos que eram dele e "O que você disse") e o
  velho sai. Nada feito lá: nada muda e ela é avisada (`redo_failed`). Ela vai pra tela principal e vê passar na fila.
- **Etapas melhores**: o prompt pede etapas pra toda tarefa que não se faz numa ação só, os passos óbvios quando
  ela não disse (sem inventar nomes, datas, lugares), e `add_steps` pra tarefa de vários passos que ainda não tem.
- **Novelo Web**: o mesmo prompt (`prompt.js`), contexto (`brain.js`), `keeper.js` (juntar, gêmea, `diaryAt`) e
  `mind.js` (`shown` no antes, idioma); a resposta da página em parágrafos e tópicos. `WebParityTest` cobre o
  contexto novo e três casos do `Keeper`.
- Testes: `KeeperAndMindTest` (diário do dia da foto, fotos numa linha, mesmo texto duas vezes, tarefa dita de
  novo, "essas" e o Hoje, a resposta que fica e volta, mudar o tipo e o que não mudou), `ReplyTest`, `ScreensTest`
  (`aStepIsKeptAsItIsWritten…`, `aQuestionIsAnsweredInLines…`, `anItemInTheWrongPlace…`; prints `02b`, `02c`, `97`,
  `98`, `98b`), os de lembrete sem "Salvar"; `WebParityTest` com o contexto de "mudar o tipo".

## Deslizar nas tarefas (1.81.0, 2026-11-20) — pausado na 1.81.1

**Pausado na 1.81.1 (2026-11-20)**, a pedido do Miguel: o deslize na linha brigava com o deslize das abas e era
fácil fazer sem querer. O que é tela voltou a ser como na 1.80.0: `SwipeRow.kt`, `Swipes.kt`, a pílula de
Desfazer, o `ic_skip` e as strings `swipe_*`/`undo*` saíram; `LibraryScreen.kt`, `TodayTimes.kt`, `Meds.kt`
(`DoseRow`) e `NoveloIcons.kt` são os da 1.80.0, e deslizar sobre uma tarefa troca de aba de novo
(`ScreensTest.aSwipeOnATaskTurnsTheTabAndLeavesItAsItWas`). **Ficou** o que é dado, porque celulares já abriram
a 1.81.0 (banco v18) e o Novelo Web já lê `skippedTimes`: o banco v18, `Repeat.skip`/`behind`/`settle`,
`Library.skipTime`/`putOff`/`restore`, `remind/Later`, o Keeper zerando as puladas, o `WebParityTest` e, na página
da tarefa, a vez pulada de hoje com o toque que traz de volta (`aTimeLetGoBeforeStillShowsOnItsPage`). Voltar o
banco pra v17 apagaria ou travaria quem já está na v18. O trabalho todo está guardado na tag
`guardado/deslizar-1.81.0` (o commit `ae6aca4`). Pra repor: `git revert` do commit "1.81.1: deslizar pausado"
e resolver o que tiver mudado nesses arquivos; os prints 90–97 e os dois testes de deslize voltam junto.

Pedido do Miguel: "swipe pra marcar, outro pra pular" — marcar já tinha o círculo; faltava **pular**. Só onde há
o que fazer com uma linha: **Hoje** e **Tarefas** (Diário, Notas, Galeria e Remédios não). Segue o que os apps de
tarefas fazem (Todoist, Gmail, Microsoft To Do): direita = concluir, esquerda = tirar de agora.

- **→ Feito** (acento): o mesmo do círculo. Uma que se repete marca aquela vez (no Hoje a da linha; em Tarefas a
  que conta agora, `Repeat.current`). Feita, deslizar de novo é **Reabrir** (tinta). Remédio no cartão da hora:
  → **Tomado** na cor da pessoa (← nada: não existe "pular dose").
- **← Pular** (tinta): uma que se repete **deixa aquela vez** (`Repeat.skip`, `Library.skipTime`): não é feita,
  não atrasa, não toca — como se não existisse. Fica em `entries.skippedTimes` (banco v18, AutoMigration, JSON de
  ms como `doneTimes`); `timesOf` não traz, `current`/`nextRing` pulam (`Repeat.behind` = feitas + puladas), e o
  `settle` (que `tick` e `skip` dividem) tira as duas listas juntas do começo depois de 24 h. Feita depois de
  pulada, é só feita. Regra nova (Keeper ou à mão) zera as puladas como zera as feitas. Na página da tarefa a vez
  pulada de hoje aparece ("14:00 · pulado"); um toque traz de volta.
- **← Amanhã** (tinta), as outras: o que fazia ela ser de hoje — prazo e lembrete de hoje ou de antes — vai pra
  amanhã na mesma hora, e o lembrete toca de novo (`remind/Later`); sem dia nenhum, ganha amanhã (sem hora); o que
  já é depois de hoje fica. Só aparece quando muda algo (`Later.can`). Em **Em andamento** não há ←: ali ela
  aparece seja qual for o dia.
- **Desfazer**: cada deslize diz o que fez numa pílula de tinta embaixo ("Pulado 14:00 · Academia"), 5 s, com
  **Desfazer** — `Library.restore` põe de volta como estava (status, vezes, prazo, lembrete, etapas que a vez
  feita zerou); dose, marcando de novo.
- **O gesto** (`ui/components/SwipeRow.kt`, `Swipeable`): a linha segue o dedo; embaixo, uma faixa suave da cor da
  ação com o desenho perto da borda — o anel fecha com o caminho (o círculo de marcar, desenhado pelo dedo) — e a
  palavra na serifa inclinada quando cabe. **Passou da linha** (30% da largura, entre 64 e 120 dp) a cor inunda a
  partir do desenho, ele dá um pulinho e o celular vibra (`GestureThresholdActivate`); soltar faz (`Confirm`).
  Antes da linha, volta. O que sai da lista desliza pra fora e a lista fecha o vão; o que fica (feita na hora,
  riscada no cartão; "Amanhã" em Tarefas) volta pro lugar já mudado. Lado sem ação só cede um pouco (diz não).
  Leitor de tela: as duas como ações do item. Desenho novo: `ic_skip` (a linha salta por cima do ponto).
- **Com as abas**: o deslize que começa numa linha é dela (como a fila embaixo do botão, 1.78) — a aba não troca;
  fora das linhas (rótulos, vãos, embaixo da lista) e tocando no nome continua trocando, e no Hoje → ainda volta
  pra tela principal fora das linhas. O toque longo de arrastar (Tarefas) segue: arrastar de lado antes dele é
  deslize, segurar parado é mover.
- **Novelo Web**: `skippedTimes` no `SCHEMA` (v18), `repeat.js` (`skippedOf`, `behind`, `skip`, `settle`),
  `keeper.js`/`library.js` zerando com regra nova. `WebParityTest`: a Comida dos meninos com uma vez pulada (Hoje
  e contexto) e os casos pular / trazer de volta / feita depois de pulada. A página não tem o gesto (é do celular).
- Testes: `RepeatTest` (`aTimeLetGoIsAsIfItWerentThere`, `leftForTomorrowAtTheSameHour`, `undoingPutsItAllBack`),
  `ScreensTest` (`aLineSwipedInHojeIsDoneOrLetGo`, `aLineSwipedInTarefasIsDoneOrLeftForTomorrow`; prints 90–97).

## Em tópicos (1.80.0, 2026-11-19)

Quem testou gostou do texto já corrigido, mas queria os assuntos mais organizados. A nota ganha, em cima do
texto, os pontos do que ficou entendido ("Em tópicos"), quando o modelo vê que valem pra ela; o texto continua
sendo dela (corrigido, editável, onde a notícia entra) e a fala crua segue dobrada em "O que você disse". Só nota:
o diário é a voz dela ("não resuma") e a tarefa já tem etapas.

- **Modelo**: `summary` no `create` (e no `update`) — uma lista de frases curtas, uma por ponto, começando pelo
  assunto quando ajuda ("Local: …"). **Ele decide se a nota pede tópicos** (quando ajudam a ver a nota de
  relance; uma senha, um dado, uma ideia não pedem) — nenhum mínimo de palavras ou de pontos no código, a pedido
  do Miguel. No mesmo pedido de sempre: nenhuma chamada a mais. O prompt também pede a nota com mais de um
  assunto em parágrafos, um por assunto.
- **Leitura** (`Points` no `Brain`): lista, um texto com um ponto por linha ou com forma (`{"assunto", "pontos"}`
  vira "assunto: ponto") — nunca derruba a resposta inteira.
- **O código só limpa** (`mind/Summary.keep`): marcadores, números e `**` fora, repetidos e vazios fora; um teto
  de 30 pontos de até 300 caracteres só pra um modelo descontrolado não encher a tela.
- **Guardado** em `entries.summary` (banco v17, AutoMigration, padrão `""`), um ponto por linha. O backup leva no
  `backup.json` (entidade serializável) e no Markdown da nota (`**Em tópicos**` + lista); compartilhar a nota leva
  também; a sincronização leva a coluna sozinha (o celular antigo ignora coluna que não conhece).
- **Atualizado** (`Keeper`): notícia com `summary` troca os pontos inteiros (o modelo vê os de agora no contexto,
  `· em tópicos: a | b`, até 400 caracteres, só em nota não sensível e na linha longa); notícia só juntada sem
  pontos mantém os que há; texto reescrito (`body`) sem pontos apaga os velhos. Editar à mão não
  mexe nos pontos (nada de chamada a cada letra).
- **Tela** (`ui/entry/NotePoints`): cartão em `Surface` acima do texto, rótulo na serifa inclinada, bolinha na
  cor de destaque, o assunto em semibold (`Summary.label`: antes de ":" nos primeiros 32 caracteres, nunca hora
  como 10:30 nem link); selecionável; nota sensível ainda escondida: borrado junto com o texto.
- **Novelo Web**: o mesmo em `web/src/core/summary.js`, `brain.js`, `keeper.js` e `ui/entry.jsx` (`WebParityTest`
  cobre o contexto, a leitura e os casos do `Keeper`).

## Novelo Web (1.79.0, 2026-11-18)

Pedido do Miguel: o mesmo Novelo no computador, ligado ao celular por QR code, tudo sincronizado nos dois
sentidos — no computador o foco é **escrever** (no celular é falar). No celular, o site só mostra "baixe o app".
O site é do servidor (novelo-server: `web/`, React; protocolo e cifra em `docs/WEB.md` de lá).

- **Cifra de ponta a ponta.** O celular cria a chave do espaço (32 bytes, selada pelo AndroidKeyStore,
  `PrefsSpace`) e manda pro servidor só registros e arquivos cifrados (`sync/SyncCrypto.kt`: HKDF → AES-GCM dos
  registros, HMAC dos nomes, AES-GCM dos arquivos). O servidor guarda bytes que não lê.
- **Registros = linhas do banco** (`sync/SyncEngine.kt`, `SyncTables`): `{t, id, r}`, sem os caminhos de arquivo
  do celular (no lugar, `media`). Versão por registro no servidor; escrita com `base`; conflito volta e é
  **juntado campo a campo** (`merge`). Ids do computador num espaço alto (2^45–2^50): os mesmos dos dois lados.
  O estado de cada registro fica em `sync_records` (banco v16): número, hash, base; **apagado** fica lembrado
  (`GONE`) pra que a mesma linha feita de novo (dose desmarcada e marcada) suba por cima.
- **Quem recebe confere**: tabela conhecida, id da linha igual ao do registro e nome igual ao HMAC dele
  (`isItself`); arquivo só de tipo conhecido e id válido; nome de arquivo vindo de fora vira um nome só
  (`PhoneMedia.safeName`).
- **Ligar** (`sync/NoveloWeb.kt`, `ui/link/LinkScreen.kt`, Ajustes › Computador): o QR tem o id do código, a
  chave pública do computador e um **segredo** que nunca passa pelo servidor; o app só aceita código do próprio
  servidor (`NoveloWeb.code`), pede confirmação ("só ligue um código que você mesmo abriu") e manda a chave do
  espaço cifrada pra pública do computador com o segredo misturado (`novelo-link-v2`). A câmera comum também
  abre o app (App Link verificado; `assetlinks.json` vem do servidor).
- **Quando sincroniza**: com o app aberto, um laço de espera longa (`NoveloWeb.live`); mudança aqui
  (`changedHere`) sobe na hora; app fechado, `SyncWorker` a cada 15 min com rede. O que veio do computador e
  pede alarme/lembrete reagenda (`reminders.sync`, `syncMeds`); texto escrito no computador sem a inteligência
  do servidor chega como captura `recorded` e o celular organiza.
- **Fotos e arquivos**: sobem cifrados (os grandes só fora do 4G, `SMALL`); a foto também numa miniatura de
  480 px; o que vem do computador desce e vai pro lugar dele (`moveFiles`). O servidor apaga o que ninguém usa
  mais (`keep`).
- **Desligar/parar**: Ajustes › Computador lista e desliga cada um ("Visto …"; um computador de outra pessoa,
  ligado com "Manter ligado" desmarcado, aparece com "só enquanto a aba estiver aberta"); "Parar" apaga o
  espaço do servidor.
- **A chave do espaço nunca fica em texto puro no celular** (1.79.1): selada pelo AndroidKeyStore; se ele falhar,
  ligar falha à vista (antes caía pra texto puro sem avisar). Só os testes (Robolectric, sem keystore) guardam
  como está. Uma chave guardada assim num celular com keystore é selada na hora em que é lida.
- **Do lado da página** (servidor): cada pedido do computador vai assinado por uma chave que não sai do
  navegador, uma aba trabalha de cada vez e um computador de outra pessoa não guarda nada (ver `docs/WEB.md` lá).
- **Paridade**: a página repete o `Brain`, o `Keeper`, as repetições, os remédios, o diário, a busca e as abas em
  JS. `sync/WebParityTest.kt` grava as respostas do app em casos fixos
  (`novelo-server/test/fixtures/web-parity.json`) e o `web-parity.test.js` de lá exige as mesmas, até o texto
  que vai pro modelo. Mudou um desses no app: rode o `WebParityTest` e o teste de lá.
- Testes: `SyncCryptoTest` (vetores iguais aos do JS, códigos, nomes de arquivo), `NoveloWebTest` (servidor
  real + um computador de teste: os dois sentidos, conflito, fotos, registro que não é a linha, dose refeita,
  parar), `WebParityTest`.

## A fila (1.78.0, 2026-11-18)

Pedido do Miguel (no metrô, sem internet): depois de falar, a tela ficava no "Transcrevendo… / Organizando…" e
só dava pra gravar uma coisa e esperar. Agora o que ela diz **entra numa fila embaixo do botão** e o botão fica
livre na hora; as coisas vão uma por uma e, sem internet, esperam e vão sozinhas quando ela volta.

- **O trabalho não ocupa mais a tela.** `Mind.state` é só o que fica em volta do botão (nada, microfone
  aberto, resposta, um aviso sem captura). O andamento é da fila: `Mind.line` (`Waiting`: o que ainda não foi
  até o fim, a mais antiga primeiro) e `Mind.going` (em que etapa está a que vai agora, com as palavras
  ouvidas). `Mind.told` leva tudo o que é dito no caminho (trabalho, resposta, o que não deu) — é o que o aviso
  de "ficou pronto/ficou esperando" (`WorkDone`) e os testes leem.
- **Onde cada uma está** (`Waiting.Where`): `GOING` (vai agora), `IN_LINE` (espera a vez), `LATER` (sem rede
  ou servidor cheio: vai sozinha), `STOPPED` (parada à mão: só volta à mão), `FAILED` (não deu: reenviar ou
  descartar; o que falta em Ajustes vira o ícone de Ajustes na linha).
- **Tela** (`ui/home/Line.kt`, `LineTray`/`LineRow`): bloco de linhas acima da barra de baixo (até ~3 à vista,
  depois rola). A que vai tem **um botão só**: o fio girando em volta do ■, um toque para (`stopWork`). Parada
  ou que não deu: ↻ reenviar e lixeira. **Deslizar a linha pro lado descarta** (o gesto é da linha: a tela não
  troca). A resposta continua aparecendo em volta do botão; se chega com o microfone aberto, espera ela
  terminar de falar (`missed`). Saíram o chip "N coisas esperando" e o "Pode minimizar ou fechar o app".
- **Sem internet, na hora** (`mind/Net.kt`, `Mind(online = …)`): com o celular sem rede nenhuma, o que precisa
  dela nem é tentado (`Ears.needsNet`/`Thinker.needsNet` → `Offline`): a captura vira `LATER` com "Sem
  internet · vai sozinho quando voltar" em vez de um pedido pendurado até desistir. Quem ouve no celular ouve
  mesmo assim (a linha já mostra as palavras) e só o organizar espera. Rede que existe mas não leva a lugar
  nenhum ainda é descoberta tentando (o "validated" do Android não serve pra dizer que não: falha em rede que
  funciona); pra isso a conexão desiste em 10 s (era 20).
- **Volta sozinha:** com o app aberto, `Net.whenBack` (rede validada de novo, 2 s depois) → `Mind.networkBack()`
  manda só as que esperavam rede, na ordem em que foram ditas. Com o app fechado segue o `WhenOnline`
  (WorkManager), como antes.
- **Ao parar de falar** a captura é gravada no banco na hora (aparece na fila) e só depois termina o pedaço
  que estava sendo ouvido; com o ouvido na rede esse pedaço espera no máximo 6 s (`AHEAD_WAIT_MS`), e sem rede
  nem espera — antes isso segurava a tela.
- Descartar a que está indo para primeiro o trabalho (`discard` → `stopWork`).
- Testes: `KeeperAndMindTest` (a fila com o botão livre, sem rede espera na hora e volta na ordem, ouvido na
  rede não é tentado, descartar a que vai, resposta que espera ela parar de falar) e `ScreensTest`
  (`57-line`, `58-line-stopped`, `01b-home-line`). O celular dos testes precisa "ter rede" (o Robolectric nasce sem).

## Visual

Aconchego: linho quente com textura de papel (`Modifier.paper()`, um ladrilho de grão desenhado
uma vez), tinta marrom e um acento só (terracota `#C2593A`; `#E8875F` no escuro, que é cacau
sob abajur). Letras: Fraunces (serifa macia, desenhada pro tamanho — `opsz`) nos títulos, nas
abas, na resposta e no texto do diário; Nunito (redonda) pra ler e fazer; Caveat (à mão) só nas
datas do diário. Os cartões, a busca e o "Hoje" têm uma costura tracejada por dentro da borda
(`Modifier.stitched`), as fotos do dia também (linha clara). O botão é um novelo: a bola com as
voltas de linha, o miolo limpo pro microfone, um ponto de costura em volta e a ponta solta embaixo
à direita (`drawYarn`, `drawStitchRing`, `drawLooseEnd` em `ui/home/Orb.kt`, os mesmos na prévia
do Tema). Ícone do app, splash e marca (`NoveloMark`) são o novelo no acento.

Em Ajustes › Tema dá pra trocar o modo (Escuro/Claro/Sistema) e a cor do acento (`NoveloAccents`:
Terracota, Framboesa, Caramelo, Oliva, Azul, Sálvia, Ameixa). Os ids são os de antes (a escolha
salva e as entradas do ícone no launcher continuam valendo): `vermilion` virou terracota,
`graphite` virou caramelo. O que vai sobre o acento é branco quente ou tinta, o que tiver mais
contraste (`onAccentFor`). A Home tem o botão e, embaixo, câmera · Hoje · busca; a biblioteca tem
a busca no alto e uma linha de palavras (Hoje, Tarefas, Notas, Diário, Galeria, Tudo) com uma
costura sob a escolhida. A aba Conexões (o grafo, `ui/graph`) está escondida por enquanto: `TABS`
em `LibraryScreen` deixa `Filter.LINKS` de fora. Cartões do mesmo grupo encostam (2 dp, cantos
redondos só nas pontas). Ajustes (1.22) é uma página só: Inteligência, Tema, Backup e Idioma, cada um uma linha dizendo em
poucas palavras como está (no acento quando falta algo) que abre ali mesmo, um de cada vez (`Fold`): o que abre
fica dentro do mesmo cartão, com os cartões de dentro na cor da página (1.22.1). Embaixo, o Novelo e a atualização.
O atalho por gesto da 1.22.0 saiu na 1.22.1.
Inteligência mostra "Quem ouve" e "Quem pensa" (cada um Novelo ou API, 1.55) e o que as escolhas pedem — o
download do ouvido quando o Novelo ouve (e a lixeira pra tirá-lo do celular, com confirmação, sempre que ele está lá) e,
pra cada API dela, provedor, endereço e chave próprios (`Job.HEAR`/`Job.THINK`, `ApiSetup`; a Anthropic pensa mas não
ouve, então quem ouve só lista provedores com `hears`), com a conexão testada sozinha um instante depois de mudar. Mesmo
provedor nas duas: "Usar a mesma chave de quem pensa/ouve" copia a chave com um toque (nunca sozinho). Ouvir pela API
(`Hearing.byApi`): a gravação inteira quando para de falar (até 20 MB), ou pedaços de 5 min nas pausas, cada um guardado
(`api:300p`); só o ouvido do celular ouve enquanto ela fala. A chave de quem ouve é `hear_by` (a antiga `hear` do Fio
podia dizer "api"). Sem o ouvido no celular, fotos e arquivos ficam sem a descrição do Omni (o texto lido nelas segue)
e a busca por sentido não depende dele (1.74.0). Primeiros passos (1.56): o 2º passo é "Quem vai ouvir você?" — o
ouvido do Novelo (baixa; sem o Baixar não segue) ou a API dela (provedor que ouve, chave, modelo; nada pra baixar).
O "Começar" do último passo só espera o ouvido quando é o Novelo que ouve (`earsNeeded`). O idioma da fala é
sempre automático (sem opção) e o backup vai sozinho todo dia (sem frequência a escolher). No diário, as fotos do dia vêm antes do texto, que fica numa página
costurada.

O nome mudou de Fio pra Novelo na 1.17.0: muda o que aparece (nome, ícone, textos, a pasta do
backup e a da galeria). Na 1.24.0, rumo à Play Store, virou Novelo em tudo: o app é `com.villamediana.novelo`
(o nome do pacote na Play não muda nunca mais), e o código (`namespace`, pastas, classes `Novelo*`, o motor
`novelo_engine`), o repositório (`Villamediana/Novelo`) e a chave de release (`~/keystores/novelo-release.jks`,
o mesmo certificado) também. Com o id novo o celular trata como outro app — o de antes (`com.villamediana.fio`)
continua instalado, e os dados passam pelo backup (exportar no antigo, importar no novo). Só o que lê backup
antigo segue com o nome de antes: a pasta `Fio/` e os arquivos `fio <data>.json`.

Navegação por deslize: as telas ficam numa linha, câmera · tela principal · biblioteca (Hoje,
Tarefas, …, Tudo). Na principal, deslizar pra direita abre a câmera e pra esquerda a Hoje
(`swipeNav`); na biblioteca as abas são um `HorizontalPager`, e na Hoje deslizar pra direita volta
(o `NestedScrollConnection` pega o que sobra da primeira página; a inclinação volta a zero sempre, mesmo
indo pra tela principal ou com um toque rápido no meio — senão, voltando logo, a Hoje ficava torta). O botão e o grafo ficam com o
próprio toque, então ali não há deslize de tela. As transições seguem o mesmo lado.

Escrever em vez de falar: o lápis leve no canto da tela principal abre um campo; o texto vira uma captura
`source = "text"` com `transcript` já preenchido e vai direto pro organizar (o modelo lê "O QUE ELA ESCREVEU").
O que ela escreve fica guardado enquanto escreve (`data/Draft`, SharedPreferences "draft", 24 h depois da última
mudança): um toque fora que fecha o campo, ou o app fechado, não perde nada; some quando ela manda.

Ações que se entendem pelo desenho são ícones (`IconAction`, com o nome pro leitor de tela): cancelar a
gravação (× solto, sem círculo, bem discreto, no modo toque), parar o organizar (■), tentar de novo (↻), descartar (lixeira), baixar/parar/apagar o
modelo, testar a API, prazo (calendário), lembrete (sino) e etapas (lista). Status, abas e "Ver feitas" seguem em
texto. Na tarefa, etapas só aparecem quando existem e "O que você disse" fica recolhido.

Nada dito duas vezes. O item é um texto só: notícia de algo que já existe entra no próprio texto (`append`,
só o que é novo, como continuação), sem "Andamento" à parte; a situação está nos status. A tela do item não
tem Conexões (os tópicos repetiam o texto e ficam na aba Conexões). O banco v3 (`MIGRATION_2_3`) juntou o
andamento antigo ao texto de cada item. Nos cartões o dia aparece uma vez: lembrete no dia do prazo mostra só a
hora, e na aba Hoje nada diz "hoje" (nem o status em "Em andamento").

## Pacotes

| Pacote | O quê |
|---|---|
| `audio/` | `Recorder`, `Wav` (ler/escrever, `Pieces.cut` no silêncio), `MicService` (um serviço em primeiro plano só: microfone enquanto grava, dataSync + wake lock enquanto transcreve e organiza, pra minimizar não parar nada) |
| `ai/Api` | OpenAI-compatível: `models`, `transcribe`, `chat`; chave em `Authorization: Bearer` e `api-key` |
| `local/` | `LocalEngine` (JNI → `app/src/main/cpp/novelo_engine.cpp`), `LocalModel` (DownloadManager + SHA-256) |
| `mind/` | `Mind` (orquestra), `Brain` (prompt, contexto, parse, datas, GBNF), `Keeper` (grava o Plan), `Recall` (busca + grafo), `Senses`/`SenseText`/`SenseIndex` (busca por sentido no celular), `Engines` (Hearing/Thinking por Ajustes), `PhotoText` (ML Kit OCR + JPEG) |
| `data/` | Room: `entries`, `captures`, `entities`, `entry_topics`, `links`, `progress`; `Library` (ações da UI) |
| `remind/` | `Reminders`, `ReminderReceiver` (Feito · Daqui a 1 h · Falar), `RearmReceiver` |
| `settings/` | DataStore + `Vault` (AES-GCM com chave no AndroidKeyStore) |
| `backup/` | `Backup` (salvar/importar), `Readable` (Markdown + snapshot), `Shelf` (pasta SAF ou disco), `Backups` + `BackupWorker` (Ajustes, WorkManager) |
| `update/` | cópia do atualizador do FreeSong (GitHub releases → PackageInstaller), repo `Villamediana/Novelo` |
| `ui/` | `home/Orb` + `HomeScreen`, `library`, `entry`, `settings`, `camera` (CameraX), `graph` (força), `Nav` |

## O prompt

`Brain.SYSTEM` descreve as ideias (o que é tarefa, nota, diário, notícia, pergunta), nunca listas de
palavras-gatilho. O modelo decide; o código só valida (tipos conhecidos, ids que existem, datas futuras).

Fotos (1.13.0): a foto tirada no Novelo (`Capture` source=photo, arquivo em filesDir/captures) é do
dia — se o dia não tem diário, `Mind.diaryFor` cria um com a data de título (`DayDiary.title`). O
diário do dia (o mais novo daquele dia) mostra as fotos do dia num carrossel (`ui/entry/DayPhotos`,
`PhotoRow`), o cartão do Diário mostra até 4 miniaturas, a aba Galeria é um mosaico de duas colunas
(`ui/library/Gallery`, `LazyVerticalStaggeredGrid`) e um toque abre `PhotoViewer` (tela cheia,
desliza, legenda + data). O Omni, no celular, diz o que se vê (`mind/FileAbout.kt`, `About.photo`;
desde a 1.31.1 — antes era o `photo_description` do modelo online) → `Capture.description` (banco v4,
AutoMigration 3→4). `PhotoRecall` acha fotos pela descrição + texto lido (OCR), do mesmo jeito do
`Recall`: na busca da biblioteca (faixa "Fotos" no topo) e nas perguntas — o contexto ganha
`FOTOS QUE PODEM TER A VER` / `FOTOS ACHADAS` (`foto#id`), o modelo devolve `show_photos` e a
resposta na Home mostra as fotos (`Capture.shownPhotos`).

Diário (1.12.0): todo relato do dia vai pro diário, mesmo quando também é notícia de uma tarefa —
aí as duas coisas: o item recebe só o que muda pra ele, o diário o relato inteiro. Um diário por dia:
`Brain.todaysDiary` (o mais novo criado hoje) vai no contexto como `DIÁRIO DE HOJE` (texto inteiro,
fora das outras listas) e o relato entra nele por `update.append` — parágrafo novo no fim, sem mexer
no que já está nem no título; sem diário hoje, cria.

Galeria (1.14.0): ao lado da câmera, na tela principal, o ícone da galeria abre o seletor de fotos do
Android (`PickMultipleVisualMedia`, só imagens, quantas ela quiser — o app não põe limite). Cada foto é
copiada pra filesDir/captures (a da galeria fica onde está) e vai pelo mesmo caminho da foto tirada no
app (`Mind.photos`, uma depois da outra, na ordem escolhida). A data é a de quando foi tirada: o EXIF
(`PhotoDate`, DateTimeOriginal com o fuso dele quando há), senão a data da galeria (MediaStore), senão
agora — então a foto cai no diário daquele dia e na busca por período. Quando é de outro dia, o
contexto diz `O QUE ESTÁ NA FOTO (TIRADA EM …)` pro modelo não tratar como coisa de hoje.

Mais na 1.14.0:

- **Mosaico** (`ui/components/Mosaic`): fotos da mesma câmera têm todas o mesmo formato, então cada uma
  ganha um formato pelo lugar (`Mosaic.shape`, recorte) e as linhas vão de ponta a ponta com larguras
  diferentes (`Mosaic.rows`): galeria, carrossel do diário e a faixa do cartão do diário (`Mosaic.strip`, até 4).
- **Descrição só pra busca**: escrita pelo Omni antes de organizar (uma olhada, no idioma do app; as fotos
  mandadas juntas lado a lado numa imagem só), guardada e passada ao modelo como `O QUE SE VÊ (o celular
  olhou)`. Seja qual for o modelo que pensa (o do Novelo ou a API dela), ele recebe só esse texto: a foto não sai do celular.
  `Capture.description` nunca aparece na tela (a 1.23.0 mostrou
  embaixo da foto; a 1.23.1 tirou a pedido). O prompt diz que o que se vê na foto não vai pro diário nem pra
  item (a foto já está no diário do dia).
- **Girar**: no visualizador, um menu leve embaixo gira a foto um quarto pra direita, com animação e escala
  que acompanha; o giro fica em `captures.turn` (banco v5) e o arquivo não é mexido (`uprightBitmap(turn)`).
- **Câmera da frente**: botão ao lado do disparador quando o celular tem as duas; sem flash na da frente.
- **Um diário por dia de verdade**: criar diário num dia que já tem vira continuação (`Keeper`); só entra
  parágrafo novo, e o dia contado de novo do começo toma o lugar (`DayDiary.merge`, vale pro append de
  diário). Dias que ficaram com dois viram um ao abrir o app e depois de importar (`Library.joinDayDiaries`).
- **ANTES DISSO**: o contexto leva a última conversa (o que ela disse, a resposta, os itens com id) pra
  "essa tarefa" ter referência; o prompt diz que é só pra entender, nunca pra criar de novo.
- **Etapas**: notícia de tarefa se divide — a fazer vira `add_steps`, feito vai em `steps_done`/`status`,
  o que completa vai em `append`, o que muda a tarefa reescreve `update.body`. Nada em dois lugares.
- **Deslize**: a inclinação da tela principal volta a zero sempre que o dedo solta (antes ficava torta
  quando ela voltava antes do fim da animação e a mesma tela era reaproveitada).

Na 1.15.0:

- **Tarefa feita sai do contexto**: o que o modelo recebe sozinho (lembranças, últimas coisas, ANTES DISSO)
  deixa de fora tarefa `done`; só a busca que ele pede (pra responder sobre o passado) traz de volta.
- **Contexto enxuto**: o que já está escrito acima é só apontado (`#id (acima)`); lembranças de 12 pra 8;
  a `Recall` com tudo e o índice das fotos só são montados quando precisam.
- **Foto**: a miniatura segue o giro na hora (`rememberPhoto` decodifica de novo quando o giro muda e mostra
  a de antes até a nova ficar pronta). Foto tirada na câmera do app vai sozinha pra galeria do celular na hora
  (`AppGraph.taken` → `ToGallery.save`, depois `Mind.stage`). No visualizador, **Baixar** (`data/ToGallery`: MediaStore em
  Imagens/Novelo, giro no EXIF da cópia, data em que foi tirada) e **Remover** (pede um toque a mais;
  `Library.removePhoto` tira a captura e o arquivo, o que foi guardado dela fica).
- **Conexões escondida**: `TABS` em `LibraryScreen` deixa `Filter.LINKS` de fora; o grafo fica em `ui/graph`.
- **Áudio que vale guardar**: a gravação continua sumindo depois de ouvida, a não ser que o modelo marque
  `keep_audio` (ela canta uma melodia pra lembrar, mostra um som). Aí `captures.sound` (banco v6) e
  `audioPath` ficam; o áudio aparece nos itens que a gravação criou ou mudou (`data/Sounds`), com um player
  leve (`ui/entry/SoundRow`: barras de `Wav.levels`, só anda enquanto toca), e o backup leva em
  `Áudios/<ano>` (com `.nomedia`), põe `[Áudio](…)` no Markdown do item e traz de volta na importação.

- **Fotos esperam e vão com o que ela diz**: câmera e galeria põem as fotos em `Mind.stage` (arquivos em
  `captures/.staged`, sobrevivem ao app fechar); a Home mostra a faixa (× tira uma, seta = `sendStaged`, o
  caminho de antes). Fala ou texto em seguida levam as fotos (`attach`: capturas de foto `DONE` com `partOf`):
  uma chamada só, a imagem é uma grade com todas (`PhotoReader.jpeg(files)`, até 9), o contexto ganha
  `AS FOTOS QUE ELA MANDOU JUNTO` e o modelo marca `"photos": true` no item a que pertencem
  (`Outcome.photos`; mais fotos depois com `update.photos`). `data/Attached` diz as fotos de cada item:
  `EntryPhotos` na tela, Markdown do item no backup. Se o que ela disse não vai adiante, as fotos seguem
  sozinhas (`letGo`).
- **Modelo local mais rápido**: o estado depois das instruções (~1.700 tokens) fica num arquivo
  (`cacheDir/model/prompt-<modelo>-<tamanho>-<versão>.bin`, `read_cache`/`write_cache` no
  `novelo_engine.cpp`) e é preparado enquanto ela fala (`nativePrime` no `warm`). Antes se perdia quando o
  modelo era solto (5 min parado) ou o app fechava.
- **Tema fora das telas** (`ui/theme/Look`): a abertura segura até as configurações carregarem; claro/escuro
  pelo `UiModeManager.setApplicationNightMode` (12+), splash na cor dela por `setSplashScreenTheme` (13+,
  `Theme.Novelo.Splash.<Cor>`), ícone por `activity-alias` (`.MainActivity` é o vermelhão de sempre, as outras
  cores `.MainActivity<Cor>`), trocado no `onStop`. A tela real é `NoveloActivity`.
- **Abertura → microfone (1.54.0, `ui/home/Opening`)**: quando a splash sai, o app já desenha a bola dela no mesmo
  lugar (`OpeningLayer` por cima de tudo, centro do `iconView`, bola de 84dp = 31,5/108 da caixa de 288dp) e tira
  a splash. A bola desce até o botão lendo `OrbSpot` (centro, raio e o centro do mic) a cada quadro, o papel some,
  saem duas ondas que param antes do texto, o pontilhado sai de dentro da bola e a ponta do fio se desenha;
  0,9 s ao todo (1.54.1: era 1,46 s com três ondas; o Miguel achou lento e com onda demais). O botão fica escondido (`Modifier.orbSpot()`) até o fim, e o último quadro é desenhado pelas
  funções do próprio `Orb` (`drawStitchRing`, `drawLooseEnd`, `drawYarn`), então a troca não mexe um pixel
  (`OpeningTest` compara: 1º quadro = splash, último = botão, Home depois = último quadro). Um toque encerra na
  hora (`dispatchTouchEvent`). Sem botão na tela (aberto num item, primeiros passos), só esmaece como antes.

Na 1.15.1: o molde de resposta no fim das instruções mostra só campos usados (antes listava todos com
null/[]/false e um modelo pequeno copiava, escrevendo à toa no celular).

## Primeiros passos, provedores e idioma (1.18.0)

- **1.30.0 — sensível e separação das fotos**: Ajustes › **Privacidade** (`PrivacySection`): "Pedir a digital pra
  ver o que é sensível" (`lockSensitive`) — o "Toque pra ver" passa pelo bloqueio do celular (`ui/lock/Unlock`,
  androidx.biometric: digital/rosto ou o PIN do aparelho; ligar e desligar também pedem); a `NoveloActivity` é
  `FragmentActivity` por isso. Num item sensível as fotos ficam borradas (cobertas antes do Android 12) com um
  cadeado até ver; tocar nelas pede como o texto. **De quem é cada foto** (`Attached`): mandada junto com algo
  dito e marcada pro item (`photos: true`), ou mandada sozinha e que virou/mudou o item (`madeFrom`). As que são de
  uma **nota** ou de algo **sensível** (`keptInside`) vivem só dentro do item: fora da Galeria, do diário do dia e
  da busca de fotos (`Library.loosePhotos`, `photos(day)`); as de momentos e de tarefas seguem soltas.

- **1.29.1**: ordem permissões → **ouvido** → backup → quem pensa. O ouvido **nunca baixa sozinho**: ela concorda
  (Baixar no Wi-Fi; fora dele, esperar o Wi-Fi ou usar dados móveis); com o download andando ela segue, e o
  "Começar" do último passo espera o ouvido no celular ("Esperando o ouvido · 63%"). A pasta do backup é
  **obrigatória** (sem "Depois"), com a dica de escolher um drive que apareça na lista (o app do Google Drive em
  geral não aparece no seletor de pastas do Android).

- **1.29.0**: na inteligência própria o botão só segue com tudo pronto (de quem é a IA → chave → conectado →
  modelo; `OwnReady`), dizendo o que falta; de quem é a IA é uma linha que abre a lista (`ChoiceLine`), nada
  marcado antes de ela escolher, e os campos só depois. O ouvido: só baixa sozinho no Wi-Fi (nunca dados
  móveis por conta própria), diz quando espera o Wi-Fi ou a internet, avisa quando falta espaço (`local_no_room`,
  checado antes; e o erro de espaço do DownloadManager) e que dá pra sair do app. Idioma troca na hora, sem
  reiniciar (`Lang` com um estado do Compose lido em cada palavra). Ajustes › Backup é só a pasta (com o último
  backup embaixo); escolher uma pasta com backup sempre traz ele (o que o app tinha fica ao lado, datado).
  Fotos: pinça e dois toques pra aproximar; aproximada, o dedo anda nela em vez de passar pra próxima.

- **Desde a 1.27.0**: quatro passos — permissões; **backup** (escolher a pasta; se ela já tem um backup do Novelo e o
  app está vazio, ele volta na hora e a pasta fica ligada a ele: `Backups.chooseAndBringBack`, nunca substitui o que
  já existe); quem pensa; e o **ouvido** (`EarsStep`): os primeiros passos só terminam com o ouvido no celular
  ("Começar" espera; o download começa sozinho no Wi-Fi já depois das permissões). Em Ajustes, a linha "No celular ·
  Ouvido do Novelo" só aparece se o ouvido sumiu (pra baixar de novo): não dá pra apagar, só desinstalando. Tema
  padrão: **claro** (`ThemeMode.of` sem escolha = LIGHT).

- **Primeiros passos** (`ui/setup/SetupScreen`), uma vez (`setupDone`; quem já usava passa por eles uma vez,
  com o que já tem marcado): 1) idioma no topo + permissões (microfone, notificações, câmera) num pedido
  só; 2) a pasta do backup; 3) quem pensa — "Inteligência do Novelo" (o modelo no celular: no Wi-Fi já
  começa a baixar; fora dele pergunta "Esperar o Wi-Fi" (`download(wifiOnly = true)`) ou "Baixar assim
  mesmo") ou "Sua própria inteligência" (`OwnSetup`, o mesmo de Ajustes › Inteligência). Tudo pode
  ficar pra depois; o que faltar aparece no acento em Ajustes.
- **Provedores** (`ai/Providers`): OpenAI, Anthropic, Kimi, Azure Foundry, OpenRouter e Outro. Os que
  têm endereço próprio só pedem a chave; Foundry e Outro pedem o endereço. A conexão é testada sozinha
  (lista de modelos). `Wire.ANTHROPIC` fala a Messages API da própria Anthropic (`x-api-key`,
  `anthropic-version`, `output_config.effort`, `fallbacks: "default"` nos modelos que aceitam); os
  outros, o jeito OpenAI. Ouvir é sempre no celular (desde a 1.19): com a API pensando, os primeiros passos
  baixam só o ouvido do Novelo. Sem provedor salvo (configurado antes) = Outro, com o endereço digitado.
- **Idioma do app** (`settings/Lang`): português por padrão (seja qual for o idioma do celular), inglês
  ou espanhol nos primeiros passos e em Ajustes › Idioma; guardado em SharedPreferences pra valer desde
  o primeiro quadro (`NoveloActivity.attachBaseContext`). Todo texto vem de `t(R.string.…)`
  (`values`, `values-en`, `values-es`), datas com `Lang.locale` e padrões por idioma (`fmt_*`). O que vai
  pro modelo (instruções, contexto) e o Markdown do backup ficam em português; o modelo responde no
  idioma em que ela fala.

## Backup (1.14.0; um arquivo só desde a 1.17.1)

**Desde a 1.28.0** (o Miguel perdeu tudo ao ligar a pasta depois de reinstalar):

- **A cada mudança**: `Backups.watch` observa as tabelas do Room (entries, captures, entities, entry_topics,
  links, progress); 4 s depois da última mudança de uma rajada sai um backup (`soon`), e o `BackupWorker.soon`
  (WorkManager, 2 min, KEEP) termina se o app fechar antes. O diário continua por cima. Nada mudou de verdade
  (mesmo SHA) → nada é escrito.
- **Nunca escreve por cima de um backup que não é dele**: se a pasta já tem "Novelo backup.zip" e este app nunca
  escreveu ali (estado vazio pra essa pasta), o arquivo é copiado antes pra "Novelo backup antes de <data>.zip",
  que aparece em Importar e volta inteiro. Escolher a pasta (primeiros passos ou Ajustes) com o app vazio traz o
  backup de volta na hora (`chooseAndBringBack`); depois de trazer, o estado já é o do arquivo (não regrava).
- **Vai tudo**: itens, fotos, áudios guardados, tópicos e ligações (Conexões), etapas/andamento, e também o que
  foi gravado e ainda não foi ouvido (volta como `RECORDED`, com o som, pra ser ouvido).

Ajustes › Backup: ela escolhe uma pasta no seletor do Android (`OpenDocumentTree`, permissão guardada
com `takePersistableUriPermission`) e o backup é **um arquivo só**, `Novelo backup.zip`, direto nessa
pasta, trocado a cada backup (só existe o último). Ao escolher, faz um na hora; depois sozinho
(`BackupWorker`, WorkManager, todo dia, com bateria e espaço; sem pasta, nada). "Fazer agora" e o
resultado do último ficam na mesma linha.

```
Novelo backup.zip
  backup.json                       tudo, com os ids: é o que o importar lê
  Diário/2026/2026-11-11.md         um por diário, com as fotos do dia (links relativos)
  Notas/<título>.md
  Tarefas/Abertas/<título>.md       status, prazo, lembrete, etapas [x]/[ ]
  Tarefas/Feitas/<título>.md
  Fotos/2026/<data hora> (<id>).jpg
  Áudios/2026/<data hora> (<id>).wav
```

- `backup/Backup.kt` (testável com `FileShelf`): lê tudo numa transação (`BackupDao`), monta o zip no
  celular (filesDir/backup-work, apagada no fim) e copia por cima do que está na pasta — só quando algo
  mudou (hash do snapshot em filesDir/backup-state.json). App vazio não escreve nada: instalação nova
  nunca cobre um backup bom. Fala ainda não ouvida (só o áudio) não vai.
- Até a 1.17.0 o backup era uma árvore de pastas (`Novelo/` ou `Fio/` com `Backups/fio <data>.json`).
  Enquanto essa pasta existir, os snapshots dela aparecem no importar e ainda entram; nada mais é escrito
  nela (pode ser apagada à mão).
- `backup/Shelf.kt`: a pasta. `TreeShelf` vai direto no `DocumentsContract` (uma consulta por pasta),
  cria como octet-stream pra nenhum provedor trocar a extensão e escreve com "wt".
- Importar: lista o arquivo (e os snapshots antigos, se houver), mostra quantos itens/fotos tem e troca
  tudo pelo escolhido, com os mesmos ids. O zip abre numa pasta do app (nada sai dela, seja qual for o
  nome lá dentro). Só com o Novelo parado (`Mind.idle`); fotos copiadas antes de mexer no banco,
  lembretes refeitos (`ReminderSync`), e o arquivo segue o que voltou. Backup de versão mais nova
  (`format`) ou estragado não entra. Com um arquivo só, o que estava no app antes de importar não
  fica guardado.
- As entidades do Room são `@Serializable`: o snapshot é o próprio banco em JSON (campos com padrão, chaves
  desconhecidas ignoradas).

## Economia (1.13.0)

- **Celular**: `Brain.chatmlHead(SYSTEM)` (as instruções, ~1.250 tokens) é o começo fixo de toda
  resposta. `nativeGenerate(keep=bytes)` roda esse começo uma vez e guarda o estado do modelo
  (`llama_state_seq_get_data`, retrato inteiro — o LFM tem camadas de convolução que não se cortam
  numa posição); nas próximas respostas `start_from` põe o retrato de volta e só roda o resto.
  Retrato que não volta certo (`seq_pos_max` diferente) é descartado e o começo roda de novo.
  Vale também com foto (`mtmd_helper_eval_chunks` a partir da posição do retrato).
- **Contexto na ordem do cache**: tarefas abertas → diário de hoje → últimas → lembranças/busca →
  fotos → item em foco → AGORA → a fala. O que muda a cada minuto fica no fim: o cache de prompt
  do servidor (automático acima de 1.024 tokens) pega instruções + tarefas + diário.
- **API**: `ApiAsks` — tudo primeiro (JSON, `reasoning_effort: low`, foto com `detail: low`); o
  servidor recusou algo → pede sem aquilo e guarda (por servidor+modelo, nesta execução) só o que
  fez dar certo, pra não pagar a recusa de novo. A foto nunca fica marcada como recusada.
- **Foto pro modelo**: 768 px (o texto dela vem lido pelo ML Kit). Outras fotos no contexto só pra
  fala/texto (não quando a captura é uma foto), até 4 no primeiro olhar, 8 quando o modelo pede busca.
- **Tela**: índice de busca de fotos montado uma vez por lista; proporção das fotos lida fora da
  thread principal (`rememberAspects`); miniaturas decodificadas no tamanho certo e guardadas num LRU.
- **Várias fotos, um olhar só (1.74.0)**: quem vê (o Novelo ou a API dela) recebe as fotos que vão juntas num
  pedido só — cada uma depois do número dela (`"1:"`, `"2:"`…, em `chatBody`/`Api.chat` com `images`) — e devolve
  um JSON `{"1": "…", "2": "…"}` (`OmniAbout.PHOTOS`, lido por `OmniAbout.numbered`): uma descrição por foto, nunca
  uma só pra todas (elas podem ser de coisas sem nada a ver). As instruções e a viagem saem uma vez, e é uma espera
  em vez de uma por foto. O que a resposta deixa de fora — ou tudo, quando o pedido falha — é olhado sozinho, como
  antes (`About.photos`; no celular o Omni segue uma por uma). O texto de cada foto continua lido no celular (ML Kit),
  uma por uma (`Mind.read`), e nada se olha de novo numa nova tentativa (`Mind.seenAll` guarda cada descrição).
- **Fotos mandadas sozinhas, juntas (1.74.0)**: as da galeria (ou soltas juntas) esperavam cada uma o seu ver e o seu
  pensar — 10 fotos, 20 pedidos em fila. Agora `Mind.photos` grava todas antes da primeira ir, e a vez da primeira
  leva as outras que esperam (`Mind.together`: fotos sozinhas não feitas, nem paradas à mão nem que derrubaram o app,
  até `MAX_SENT_SEEN` = 9): um olhar e **um** pensar pra todas (`Mind.photosTogether`), do jeito das fotos mandadas
  com uma fala — cada uma numerada com a data dela, o que se vê e o texto inteiro (até 1.500 caracteres,
  `Brain.TOGETHER_TEXT`), e no fim `ELA SÓ MANDOU AS FOTOS, SEM DIZER NADA.`; cada item diz em `photos` quais são
  dele. A vez de cada uma das outras na fila não faz nada (`carried`). Cada foto segue sendo uma captura sozinha (a
  galeria, o diário do dia dela, a busca): guarda os resultados que a têm (`holdsPhoto`); a mais nova guarda a
  resposta inteira (é a que a próxima conversa olha, `lastDone`). `Attached.madeFrom` só dá à foto o item que tem o
  número dela quando o item tem números (`pics`); sem números — toda foto sozinha antes da 1.74.0 — tudo o que ela fez
  é dela, como sempre. Deu errado (sem rede): todas esperam e vão juntas de novo.
- **Silêncio curto no que vai ouvir (1.74.0)**: o que vai pro servidor do Novelo ou pra API dela é uma cópia com os
  silêncios longos encurtados (`Pieces.squeeze`: mais de 1 s quieto fica com 0,4 s, metade em cada ponta; quieto é
  ~17 dB abaixo da voz dela e nunca acima de um sussurro). Ouvir é pago por segundo e esperado por byte; a gravação
  guardada não muda, e os pedaços (e o recomeço de onde parou) seguem os mesmos.
- **Microfone esquecido fecha sozinho**: o `Recorder` marca a última vez que ouviu voz (`quietMs`: 60 ms seguidos acima
  do nível que `Pieces.isSilent` ouve como som, então uma batida sozinha não conta) e o `Mind.watch` olha a cada segundo:
  2 min sem voz (`QUIET_MS`) ou 15 min aberto (`LONGEST_MS`, pra TV ligada, que não é silêncio) fecham como o "parar".
  O celular vibra duas vezes curtas (`MicHolder.closedByItself`, permissão `VIBRATE`; ainda em primeiro plano, então
  vibra com a tela apagada). O que ela disse segue normal; sem voz nenhuma, nada é guardado nem ouvido e a tela diz
  `closed_quiet`. Quem fecha a gravação (botão, notificação ou o `watch`) pega o `live` (`takeLive`): só um fecha.
  Chegando nos 15 min ela sente, de leve e cada vez mais (`Mind.CLOSING_SOON`): 1 toque fraco faltando 2 min, 2 faltando
  1 min, 3 faltando 30 s (`MicHolder.closingSoon`, curtos e suaves onde o celular regula a força; o fechar é mais firme).
  Na tela, embaixo do relógio, uma linha pequena "fecha sozinho em 1:59" nos últimos 2 min (`Listening.closesAt`,
  `CLOSING_SHOWN_MS`), apagada e no acento nos últimos 30 s: dá pra parar e gravar de novo.
- **A resposta passa**: resposta (e aviso que não pede nada, sem captura nem ajuste) sai da tela sozinha 30 s depois
  (`ANSWER_MS`, `Mind.fade`), mesmo com o app fechado — então quem abre depois encontra o Novelo pronto pra ouvir. Um
  toque na resposta (ler, rolar, um cartão) recomeça os 30 s (`Mind.reading`).
- **Ver e pensar continuam separados** (pensado na 1.75): juntar o olhar ao pensar pouparia só as instruções do olhar
  (~80 tokens) e a descrição relida (~100), mas a imagem iria em toda nova chamada de pensar (busca, outro modelo), o
  pensar teria que ver imagens (menos modelos e sem os grátis) e a descrição precisa existir sozinha (busca, sentido).
  Ouvir em pedaços de 28 s custa o mesmo que de uma vez (as instruções de ouvir, ~60 tokens, a mais por pedaço; o
  silêncio já vai encurtado e pedaço calado nem sai) e deixa ouvir enquanto ela fala.

## Alarme (1.76.0)

- **Lembrete com hora toca como alarme**, e os horários de remédio também: `Entry.alarm` e `Med.alarm` (banco v15,
  ligados por padrão; o modelo escreve `"alarm": false` quando ela pede só um aviso, e `true` pra voltar). Em Lembrete
  (`ReminderSheet`) e no remédio, a linha "Tocar como alarme" (`AlarmToggle`); o cartão do lembrete mostra o
  despertador (`ic_alarm`) em vez do sino quando toca.
- **Na hora** (`Reminders.alert`, `MedAlarms.notify`): com alarme, `AlarmService` (serviço em primeiro plano,
  `systemExempted` no 14+, o tipo que o Android dá a quem tem alarme exato e continua um alarme; um alarme exato
  pode iniciá-lo em segundo plano). Toca o som de alarme do celular (`USAGE_ALARM`, do baixinho ao cheio em 20 s,
  em loop, com foco de áudio: a música pausa; numa ligação, só vibra) e vibra em ciclo, até ela tocar em Parar,
  Mais 10 min ou Feito/Tomado — ou 2 min passarem (`RING_MS`): aí fica quieto e vira a notificação de sempre
  (`show`/`post` com `silent`), nada se perde. Um toca por vez; o que tocava vira a notificação de sempre.
- **Tela bloqueada**: tela cheia (`AlarmActivity`, `showWhenLocked`/`turnScreenOn`, `USE_FULL_SCREEN_INTENT`): a hora
  grande, o que é, o novelo respirando e um Parar redondo com uma onda saindo. Com o celular na mão, a notificação
  no alto com os mesmos botões. Sem permissão de notificação, ou o Android não deixando o serviço subir, ou mais de
  10 min atrasado (celular desligado na hora, `LATE_MS`): só a notificação. Feito no app (ou tomado) para o que toca.
- **Ajustes › Alarme (1.77.0)** (`AlarmSection`):
  - **Som do alarme** abre o seletor de sons do próprio Android (`ACTION_RINGTONE_PICKER`, `TYPE_ALARM`): ela ouve cada
    um e pode pôr um seu. Fica em `NoveloSettings.alarmSound`; vazio é o do celular.
  - Um som que este app não consegue abrir não é guardado: aparece um aviso.
  - Na hora de tocar, `AlarmService.sounds` tenta o escolhido, depois o alarme do celular, a notificação e o alarme do
    Android. Um som apagado depois não deixa o alarme mudo.
  - **Novos lembretes tocam como alarme** (`alarmByDefault`, ligado por padrão) decide como nasce o que tem hora:
    - o que o modelo cria (`Keeper` e `MedKeeper`, quando ela não disse `alarm`);
    - o remédio feito à mão (`Library.newMed`);
    - o primeiro lembrete posto à mão (`ReminderSheet`; um lembrete que já existia fica como estava).
  - O modelo só escreve `alarm` quando ela pede ("com alarme" vira `true`, "só me avisa" vira `false`), então os dois
    jeitos do ajuste funcionam com o mesmo texto do sistema.

## Tempo a partir de agora (1.76.0)

"Daqui a 10 minutos", "em 30 segundos", "daqui a uma hora e meia", "há 20 minutos": o modelo não faz a conta, escreve
só o tempo (`"+10m"`, `"+30s"`, `"+1h30m"`, `"+2d"`, `"-20m"`; `Brain.relative`) e o celular soma no relógio dele,
até o segundo, a partir de quando ela disse (`Keeper.apply(saidAt)`: a captura de voz guarda a hora do parar, a de
texto a do enviar; foto não, a data dela é de quando foi tirada). Um lembrete assim que já passou enquanto o pedido
andava toca na hora, em vez de sumir. Vale pra prazo, lembrete, pergunta de como está e dose dada ("dei há 20 min").

## Motor no celular

`novelo_engine.cpp` usa só as APIs C de `llama.h`, `mtmd.h` e `mtmd-helper.h` (llama.cpp v0.9.0):

- `transcribe`: `mtmd_bitmap_init_from_audio` + prompt ChatML com `Perform ASR.` (idioma automático),
  `mtmd_helper_eval_chunks`, guloso, sem `<|audio_start|>`/`<|mixed_start|>` (resposta só texto).
- `generate`: um prompt pronto e uma foto no marcador de mídia, texto saindo: o Omni diz o que vê na foto (pra
  Inteligência do Novelo, que pensa só com texto).

O prompt de ASR é o mesmo do `llama-server` pro LFM3 (e o do card do LFM3-Omni) (`common_chat_get_asr_prompt`): sistema
`Perform ASR in <idioma>.` e o áudio sozinho na fala do usuário.

O build só inclui o nativo com `-Pnovelo.llama=<pasta do llama.cpp>`. O `release.sh` baixa o llama.cpp
numa pasta temporária (`tools/fetch-llama.sh`), compila e apaga tudo no fim (a pasta, `app/.cxx` e o
que o CMake gerou): nada do motor nem do modelo fica no servidor; o modelo só existe no celular,
baixado do Hugging Face. Sem o nativo, `LocalEngine.available` é falso e Ajustes diz que não vem.
Arquivos (`LocalModel`): `LFM3-Omni-2B-Q4_0.gguf` (1,05 GB) + `mmproj-LFM3-Omni-2B-Q8_0.gguf` (507 MB, visão e
áudio), o "Ouvido do Novelo". Uma barra só: as partes vêm uma depois da outra (`wanted.txt` lembra o pedido se o
app fechar), a notificação diz "Novelo" e não o nome de modelo, cada parte tem seu `.ok` com o SHA-256 conferido.
Fora do Wi-Fi o "Baixar" pergunta antes (esperar o Wi-Fi ou baixar assim mesmo), nos primeiros passos e em
Ajustes. Quando termina, o que esperava por ele vai sozinho (`AppGraph` → `retryPending`). Ouvir depende dele:
desde a 1.20.1 não há como apagá-lo em Ajustes (ele vem nos primeiros passos e fica). Até a 1.6 quem ouvia era o LFM3-Audio;
na 1.19 o celular pensava com d1-2B + LFM3-1.7B (saiu na 1.20: lento pra fala do dia a dia). O que sobrou disso
é apagado ao abrir (`LocalModel.LEFTOVERS`).

## Inteligência do Novelo (embutida desde a 1.73.0)

Quem ouve, vê e pensa, por padrão, é o servidor do Novelo (repo `novelo-server`; protocolo em `docs/PROTOCOLO.md` de lá). O app
continua dono da lógica: monta o pedido inteiro e o servidor só escolhe o modelo, chama e devolve.

- **Fontes** (`settings/Source`): `NOVELO` (servidor), `LOCAL` (Omni no celular; ouve e vê, não pensa) e `API` (a dela). Chaves novas
  no DataStore (`hear_src`, `see_src`, `think_src`); das antigas só se carrega "api" (quem escolheu a própria API continua nela; o
  resto passa pro Novelo). Num build sem servidor, ouvir e ver nascem em `LOCAL`.
- **Cliente** (`server/NoveloServer`): registra o aparelho sozinho (desafio → chave nova no AndroidKeyStore com atestado →
  `/v1/devices`), assina cada pedido (`v1\nMÉTODO\ncaminho\nhora\nid\nsha256`), repete com o **mesmo id** se a conexão cair
  (o servidor responde uma vez só), registra de novo em `unknown_device`, acerta o relógio em `stale_time`, e lê erro mesmo em
  corpo 200 (a resposta pode começar antes do desfecho). `server/Identity`: `KeystoreBox` (P-256, só assina) e `Install.id`
  (hash do `ANDROID_ID`: o teste não recomeça ao reinstalar).
- **Ouvir** (`Hearing.byServer`): os mesmos pedaços de 28 s cortados nas pausas, cada um como `input_audio` (WAV), também enquanto
  ela fala (`ahead`). **Ver** (`Seeing.online`): a foto como `image_url`. **Pensar** (`Thinking`): JSON + pouco raciocínio;
  resposta que não é plano é pedida de novo com `X-Novelo-Not` (até 3 modelos).
- **Plano** (`Plan`): `plus`, `trial` ou `ended`, sempre a palavra do servidor (`/v1/me`, o registro, ou um `402 plan`), guardada
  nas prefs. `ended` → `Missing.NOVELO` na Home e a tela de Inteligência aparece pra ela seguir com Celular ou API.
- **Telas**: primeiros passos = permissões → backup (`SetupScreen`, `choosing = false`); Ajustes › Inteligência escondida
  (`SHOW_INTELLIGENCE = false`, `intelligenceShown`) enquanto ela está toda no Novelo e ele atende.
- **Fora do app desde a 1.73.0**: a chave da OpenRouter embutida (`NoveloKey`) e o rodízio de modelos grátis (`NoveloModels`); o
  rodízio agora é o último recurso do servidor.
- **Busca por sentido**: no celular desde a 1.74.0 (ver "Busca por sentido"); nada vai pro servidor.
- **Código do aparelho**: Ajustes, embaixo da versão (`NoveloServer.code`): é o que ela informa pra pedir que o servidor
  apague o registro do aparelho dela.
- **Build**: `NOVELO_SERVER_URL` em `~/.config/novelo/server.env` → `BuildConfig.NOVELO_SERVER`.

## Busca por sentido (no celular desde a 1.74.0)

Até a 1.73 o sentido vinha de palavras pedidas a um modelo a cada busca (o Omni no celular, ou quem pensa pelo
servidor). Agora cada coisa guardada tem o seu sentido como números, feitos uma vez no celular e guardados:

- **Modelo**: EmbeddingGemma 2 (Google, Apache 2.0), `embeddinggemma-2-UD-Q4_K_XL.gguf` da Unsloth (175,7 MB, revisão
  `031f0d4b`, SHA-256 conferido como o Omni) — `LocalModel.SENSE`, pasta `models/sense`, baixado sozinho no primeiro Wi-Fi
  (`NoveloApplication`; Ajustes › Busca por sentido mostra, e deixa baixar com dados ou tirar). Roda no mesmo llama.cpp do
  Omni (`novelo_sense.h`, chamado por `SenseEngine` no JNI de `novelo_engine.cpp`), com pooling do próprio modelo, e tem
  handle e trava próprios (nunca tira o Omni da memória); solto depois de 2 min sem uso (~190 MB). Sem o motor (build de
  debug, testes): `NoEmbedder` e a busca acha pelas palavras.
- **Espaço** (`Space.EG2_512`): os 512 primeiros dos 768 números (o modelo é treinado pra ser cortado), de comprimento 1;
  busca = `task: search result | query: …`, item = `title: … | text: …`. Outro modelo, tamanho ou prompt = outro `id`, e tudo
  é feito de novo sozinho.
- **O que vira sentido** (`SenseText`): nota/tarefa/diário — título (o do diário é a data: `none`), texto, etapas, e no
  primeiro pedaço as tags e os nomes do grafo; até 1.000 caracteres vai inteiro, mais que isso em pedaços de até 800 desde o
  começo (parágrafos, linhas, frases), então o que se soma no fim (o diário do dia) não muda os pedaços de antes; até 32
  pedaços. Sensível: só título, tags e nomes, nunca o texto. Foto: o que se vê e o texto lido (até 1.000). Arquivo: o nome
  e o que ele é.
- **Guardado** (`data/Vectors`, banco v14): um por pedaço (`kind`, `itemId`, `chunk`), com o espaço, o hash do texto
  (SHA-256, 64 bits), onde o pedaço começa e os números em 8 bits com uma escala (erro medido < 0,003 no cosseno). Sem
  chave estrangeira: o que sobra de algo apagado sai na próxima passada.
- **Passada** (`Senses`): toda mudança em entries/captures/entities/entry_topics marca uma passada 2 s depois; ela faz só o
  que falta ou mudou (o mesmo texto de novo — um item que volta, uma cópia — pega os números que já existem), tira o que
  não existe mais, e espera (ou para) enquanto o Mind trabalha. Peça que o modelo não consegue não é tentada de novo na
  mesma execução. Uma passada que mudou algo pede um backup.
- **Backup**: `vectors.bin` ao lado do `backup.json` (`VectorsFile`: "NVEC", versão, espaço, tamanho; cada um com tipo,
  item, pedaço, começo, hash, escala e números). Entra na impressão digital do backup (os hashes, não os números): só vetores
  novos já fazem um backup novo. Importar põe de volta os vetores do mesmo espaço de itens que voltaram; backup antigo (ou de
  outro espaço) deixa a tabela vazia e a passada faz tudo de novo. Um app antigo ignora o arquivo.
- **Buscar** (`LibraryScreen`): o que ela digitou (180 ms depois) vira números no celular (~50 ms; memória de 64 buscas)
  e é comparado com todos (`SenseIndex`, tudo em memória, alguns ms): cada item pelo pedaço mais perto, nada abaixo de 0,62
  nem a mais de 0,07 do mais perto (medido: o que a busca procura ≥ 0,65; nove em dez do resto < 0,64). Palavras e sentido
  viram uma ordem só (`Fuse.rrf`, as palavras pesam um pouco mais): achado dos dois jeitos vem primeiro. Notas, fotos (só
  as soltas) e arquivos (fora de algo sensível). As palavras marcadas nos cartões são só as dela.
- **Perguntar** (`Mind.think`): o que está perto do que ela disse pelo sentido vai pro modelo junto com o que as palavras
  acharam (lembranças e fotos; nas buscas que o modelo pede também), esperando o sentido no máximo 1,5 s.
- **Conferido no computador** (`tools/sense-check`): o mesmo `novelo_sense.h` com o mesmo modelo dá os mesmos números do
  `llama-embedding` do llama.cpp (cosseno 1,000000) e acha a nota certa em primeiro nas 11 buscas inventadas (PT/ES/EN, ex.:
  "hay algún número de reparos" → "Telefone do encanador"); ~70 ms por nota em 2 núcleos. Os vetores dessas notas
  inventadas estão em `app/src/test/resources/sense` (`SenseIndexTest`).

## Arquivos (1.31.0)

**O que vai junto, cada um no seu lugar (1.31.4).** O que ela fala e as fotos/arquivos que manda junto podem
ser de coisas sem nada a ver: cada foto e cada arquivo chega numerado ao modelo (com o que o Omni disse de
cada um, uma olhada por foto) e cada item diz quais são dele — `"photos": [1]`, `"files": [2]` (`Picks`;
`true` ainda vale como "todos"). O `Keeper` troca os números pelos ids das capturas (`Outcome.pics`/`docs`;
`photos`/`files` = todos, como antes) e o `Attached` vê cada foto/arquivo por si. O que não é de item nenhum
fica solto: a foto na Galeria e no diário do dia; o arquivo no diário do dia (só lembrança do dia — documento
sempre tem a nota dele). No diário vai só o relato do dia, nada sobre o que ela mandou. O que vai junto não
conta como "a última conversa" (`lastDone` ignora `partOf`).

O ícone de folha na barra de baixo (ao lado da busca) anexa arquivos de qualquer tipo
(`OpenMultipleDocuments`). `AppGraph.fromFiles` copia cada um pro app e eles esperam na bandeja das fotos
(`Mind.stageFiles`, `Staged.name` ≠ null): enviados assim, cada um vai sozinho (`Capture.FILE`); com o que
ela fala ou escreve, vão junto (`partOf`). O arquivo fica em `captures/files/<quando>-<n>/<nome dele>`, com
nome, tipo e tamanho na captura (Room v7: `filePath`, `fileName`, `fileMime`, `fileSize`).

O app não lê o arquivo: só o começo da primeira página (`mind/FilePeek`, até `Brain.PEEK` = 800
caracteres): texto puro; Word/Excel/PowerPoint/OpenDocument pelo XML de dentro do zip (primeira página,
palavras da planilha, primeiro slide); PDF com a primeira página desenhada (`PdfRenderer`) e lida pelo ML
Kit; imagem pelo ML Kit. Com isso, o nome e o que ela disse, o Omni escreve no celular o que o arquivo é
(`About.file`, uma frase; sem texto nenhum, ele olha a primeira página como imagem — `FilePeek.look`). Isso
fica na captura (a busca) e é o que o modelo online recebe ("o que é: …"), nunca o começo do arquivo (só se o
Omni não disse nada). O modelo online só classifica: põe o número do arquivo em `"files": [n]` do único item onde o arquivo mora — em geral uma nota sobre ele. Sem item marcado (ou com o item apagado depois), o arquivo é do
diário do dia (`Attached.fileHomes`: o primeiro item marcado que ainda existe, senão nenhum).

Na tela: o item mostra seus arquivos debaixo do texto (`ui/entry/Files.kt`, um toque abre no app que ela
escolher, via `FileProvider` em `captures/`). Desde a 1.48.0 cada um é um cartão com a vista prévia em cima
(`ui/entry/FilePreview.kt`, feita fora da thread principal e guardada num LruCache): PDF = a primeira página
(PdfRenderer, 960 px de largura, mostra o topo até 260 dp), foto = ela, vídeo = um quadro a 1 s, texto/Word/
planilha/slides = as primeiras linhas (`Peek.of`); áudio e o resto ficam só na linha; item sensível não
revelado = só a linha borrada, sem prévia; o diário do dia mostra os soltos do dia. A aba **Arquivos**
(`Filter.FILES`, todos por dia) saiu na 1.47.0 a pedido do Miguel: cada arquivo mora no seu item (tarefa,
diário, ou nota — que já tem a sensibilidade). Os de item sensível ficam fora da busca (no item, borrados como
o resto). A busca acha pelo nome e pela descrição (`FileRecall`, com as palavras do Omni
também). Backup: `Snapshot.files` → `Arquivos/<ano>/<data hora> (<id>) <nome>`, link no Markdown do item, e
o import devolve com o nome dele.

## Lembretes que se repetem (1.34.0)

`Entry.repeat` (Room v8) guarda a regra (`remind/Repeat`): todo dia, dias da semana (1 = segunda) ou todo mês
num dia, sempre com hora. O modelo diz `"repeat": {"every": "day" | "week" | "month", "days": […]}` (o
`remind_at` é a primeira vez; `{"every": "none"}` para). Pela tela, o Lembrete abre `ui/entry/ReminderSheet`
(dia, hora, Repetir e os dias da semana). Quando o alarme toca, o próximo já é armado (`ReminderReceiver.fire`).
Uma tarefa que repete, concluída (no app, na notificação ou falando), fica registrada como feita
(`Progress`) e volta aberta pra próxima vez, com as etapas zeradas e o prazo junto (`Repeat.done`).

- **Vários horários no dia (1.65.0):** `Repeat.times` (["10:00","14:00","20:00"]; vazio = só `time`, o JSON
  antigo lê igual). `next` passa por cada horário; feita às 10h30, a tarefa volta pras 14:00. O modelo manda
  `repeat.times`; no lembrete, com repetição, dá pra adicionar/mudar/tirar horários ("todo dia às 10:00, 14:00 e 20:00").

## Arrastar à mão (1.35.0)

Etapas: o círculo marca; segurar a linha arrasta pra outra posição (`ReorderableColumn`, biblioteca
`sh.calvin.reorderable`); um toque no texto escreve de novo (vazio = apaga a etapa; o editor confirma uma vez
só). Aba Tarefas: segurar e arrastar muda a ordem dentro do grupo (fazendo, a fazer, esperando) —
`Entry.position` (Room v9), salvo ao soltar (`Library.reorder`); tarefa sem posição (nova) vem antes, pelo
prazo, a mais nova primeiro.

## Importar diário (1.36.0 – 1.40.0, removido na 1.41.0)

Ajustes › Backup › Importar diário trazia o export do One Goal (zip ou pasta, uma pasta por dia) pro diário e
pra galeria. Serviu pra trazer o diário uma vez e saiu na 1.41.0 a pedido do Miguel (código no histórico do
git, `importer/` até `b514cce`).

Na 1.37.0, o diário passou a vir em parágrafos: o prompt (`Brain.SYSTEM`) pede pra dividir o relato como ela
dividiria escrevendo — outro assunto, momento ou lugar, parágrafo novo (`\n\n`). Na 1.38.0, o deslize do início
pras outras telas passou a seguir 70% do dedo (`SWIPE_FOLLOW = 0.7f`).

## Diário longo (1.42.0)

- **Alça na borda** (`ui/library/FastScroll.kt`, lista com 30+ linhas; na 1.42 só no Diário): entra deslizando
  quando a lista anda e sai 1 s depois de parar (sumida, não fica nada na borda nem pega toque). Na 1.43.0 a faixa
  inteira da direita (40 dp) pega o dedo, não só a alça: ela vem pra baixo do dedo e a lista vai junto
  (`scrollToItem`), com uma etiqueta ao lado dizendo o mês ("Abril 2026") — a primeira entrada fica a um arrasto.
  Na 1.44.0, sem tremer e sem pop: o lugar da alça é `scrolled()` (itens acima da tela contra acima + abaixo, o de
  cima e o de baixo pela parte fora de vista — contar os itens na tela fazia ela pular quando entrava um cartão
  alto ou um rótulo baixo); o dedo parado na divisa entre dois dias não sacode a lista (`nextItem`, só troca
  0,8 item depois); ao soltar a alça desliza do dedo até o lugar da lista e a etiqueta some em fade; some em
  560 ms (FastOutSlowIn). No fundo da faixa, a lista vai até o fim de verdade.
  Na 1.45.0, em todas as abas (fora a busca): Notas, Tudo, Arquivos (até a 1.46) e Galeria dizem o mês (`month()`); Hoje e
  Tarefas dizem o grupo (Atrasadas, A fazer…).
- **Volta pro mesmo lugar**: a biblioteca fica num `SaveableStateHolder` (`rememberLibraryKept` no `NoveloRoot`)
  enquanto estiver na pilha; abrir uma entrada e voltar mantém o scroll de cada aba e a busca. Voltou pra home,
  o estado é apagado e entra do topo.
- **Hoje sem "Guardado hoje"**: oculto por `SHOW_KEPT_TODAY = false` em `sectionsFor` (o código fica, pra voltar
  se o Miguel quiser).
- **Aba Tudo oculta** (1.46.0): saiu de `TABS` como Conexões; o código fica. A busca (da home, `Filter.ALL` com
  `search = true`) continua procurando em tudo; com a busca vazia, a página é a primeira aba (Hoje).

## Menu do item e sensível (1.49.0)

- **⋮ por tipo** (`ui/entry/ItemMenu.kt`, `ItemMenu` + `MenuAction`): tarefa = Apagar; nota = Compartilhar,
  Marcar/Tirar de sensível, Apagar; diário = Marcar/Tirar de sensível, Apagar. Saíram os "Virar …"
  (`Library.setKind` fica pro modelo). Cartão redondo com ícone fino; Apagar em vermelho sob uma linha.
- **Apagar** pergunta com o diálogo do Android (`ConfirmDialog`, era a folha `ConfirmSheet`), também pra arquivo.
- **Compartilhar nota** (`shareNote`): folha de compartilhar com título + texto e os arquivos e fotos dela
  (`ACTION_SEND_MULTIPLE`, ClipData pra permissão passar pelo seletor).
- **Segurança**: "Tirar de sensível" pedia nada — dava pra destrancar sem a trava. Agora `needsLock`:
  item sensível com a trava ligada (e o celular com uma) pede a trava pra tirar de sensível SEMPRE, e pra
  compartilhar/apagar enquanto ainda escondido.
- **Segurar no arquivo** (1.50.0): menu com Abrir, Compartilhar (`shareFile`) e Apagar (diálogo "Apagar este
  arquivo?"); escondido, segurar só pede pra ver.
- **Notas à mão** (1.51.0): a aba Notas é uma lista só (sem rótulo de dia), na ordem que ela deixa — segurar e
  arrastar como nas tarefas (`Entry.position`, `Library.reorder`); `byHand`: as não movidas (novas) primeiro,
  a mais nova em cima, depois as movidas na ordem delas. O cartão diz o dia (`EntryCard(dated)`).
- **Fotos no cartão do Diário** (1.52.0): carrossel (`DayThumbs`, `LazyRow` de larguras diferentes, 112 dp) que
  desliza de lado; a próxima cortada na margem diz que tem mais, e a linha do cartão conta ("6 fotos"). Um toque
  abre a foto grande (`PhotoViewer`) com as do dia, sem abrir a entrada; fechar volta onde estava. Na 1.53.1 o
  carrossel guarda o arrasto (`KeepSideways`, nestedScroll que consome a sobra e o fling): no fim ele para,
  não passa pra troca de aba.
- **+ do Diário** (1.53.0): ao lado da busca, só na aba Diário e só enquanto hoje não tem entrada (um diário por
  dia: faz o de hoje, não de outro dia). Abre a entrada nova; saindo sem nada, não fica; escrita sem título,
  ganha o do dia (`Library.dropIfEmpty`).
- **Prévia escondida**: no item sensível não revelado, a prévia do arquivo aparece borrada (20 dp) como o texto;
  sem blur (Android < 12), só o lugar dela.

## Travinha da Home (1.58.0)

- `ui/home/Ready.kt`: `missing(settings, ouvido, motor)` diz o que falta pro que ela escolheu — o ouvido no
  celular quando o Novelo ouve (build sem motor, só de teste, não conta), a API de quem ouve, a API de quem pensa.
- Faltando algo: o botão mostra um cadeado no lugar do mic e o toque não grava (só sacode o cartão, `nudge`); embaixo,
  o `ReadyCard`: o ouvido baixa ali mesmo (`LocalDownload`, com Wi-Fi/dados e progresso) ou "ou ouvir pela sua API";
  as APIs com "Configurar", que abre Ajustes já na Inteligência (`Screen.Settings(ai = true)`; o problema que
  pede Ajustes também abre lá). A abertura pousa no cadeado (`OrbSpot.locked`): o mic vira cadeado no caminho.

## Categorias das tarefas (1.57.0)

- **Onde vive:** `Entry.category` (texto, só tarefa; banco v10 por AutoMigration). Sem tabela à parte: a categoria
  existe enquanto alguma tarefa a tem. `data/Categories`: `clean` (curta, maiúscula), `fold` (sem caixa nem acento),
  `pick` (o nome escrito de outro jeito é o que já existe), `inUse` (as com mais tarefas abertas primeiro).
- **O modelo:** vê `CATEGORIAS DAS TAREFAS` no contexto e `· categoria X` em cada tarefa; põe `category` no `create`
  e no `update` (mudar de categoria) e `categories: [{name, to}]` pra renomear, juntar (o `to` é outra que existe) ou
  tirar (sem `to`). Regra no prompt: usar as que existem, criar só quando nenhuma serve, poucas e amplas.
- **Sozinho ao abrir:** `mind/Organizer` roda uma vez por início do app (`NoveloRoot`): as tarefas abertas sem
  categoria vão em lotes de 30 pra quem pensa, com as que existem; resposta `{"id": "Categoria"}`. Sem inteligência
  pronta ou sem rede, nada; tenta na próxima vez. Sem botão "Organizar" (pedido do Miguel).
- **Tela:** Tarefas ganha a linha de filtros (Todas · categorias, com o pontinho de cor `CategoryColors`, estável
  pelo nome); cada cartão diz a dele (Hoje e Tarefas, quando não está filtrado). Segurar continua sendo arrastar;
  filtrado, a ordem nova entra na do grupo inteiro (`mergeOrder`). Na tarefa, o chip "● Casa ⌄" abre as categorias:
  tocar muda, o lápis renomeia (no nome de outra, junta), e "Nova categoria".
- **Juntas por categoria (1.59.0):** em cada grupo de Tarefas (`arrange`), o que ela arrastou fica na ordem dela; as
  outras (novas, nunca arrastadas) entram depois da última da mesma categoria; categoria que ainda não está ali (ou
  nenhuma) vai pro topo, junta, as categorias com mais tarefas primeiro. Trocar de categoria (ela ou o modelo) tira
  a tarefa do lugar manual (`position = NULL`) e ela vai pro grupo da nova. Banco v11 (`MIGRATION_10_11`): a ordem
  manual de antes das categorias foi solta uma vez, pra cada grupo começar arrumado.
- **Um grupo por categoria (1.63.0):** Tarefas deixou de agrupar por status: cada categoria é um grupo com o nome
  em cima (as com mais tarefas abertas primeiro; categoria sem tarefa aberta não aparece), as sem categoria no topo
  ("Sem categoria"). Dentro, as novas em cima e depois a ordem dela (`inOrder`); arrastar só dentro da categoria.
  O cartão diz "Fazendo"/"Esperando" quando o modelo põe. **Feitas dobradas:** em Tarefas ("Feitas") e no Hoje
  ("Feitas hoje") o grupo das feitas é um cabeçalho com o número e uma setinha (`FoldHeader`); aberto, os cartões
  descem logo abaixo dele, sem arrastar.

## Remédios (1.61.0)

- **Onde vive:** tabelas próprias, não é `Entry` (remédio não é tarefa): `meds` (`Med`: nome, `strength` "500 mg",
  `dose` "½ comprimido", `amount` "250 mg", `person` (null = ela), `times` JSON "HH:MM", `everyHours`, `days` JSON
  1–7 (vazio = todo dia), `startsAt`, `endsAt` (fim do último dia; null = contínuo), `notes`, `photoId`) e
  `med_taken` (`medId`, `at` = o horário, `takenAt`). Banco v12 por AutoMigration; vão no backup (`Snapshot.meds`).
- **Horários:** `meds/Doses` (puro): os horários de um dia (`day` → `Slot(at, meds)`, os do mesmo horário juntos),
  o próximo (`next`), "de N em N horas" (`every`), dias que faltam e o fio do tratamento (`progress`), e a conta da
  dose (`amount`: 500 mg × ½ comprimido = 250 mg; só em unidades — gotas e ml não). `meds/MedText`: tudo em palavras.
- **Lembrete:** `remind/MedAlarms` arma um alarme só, no próximo horário de qualquer remédio. Ao tocar, os do
  horário que ainda não foram tomados vêm num aviso só ("Remédios das 08:00", um sozinho com o nome dele), com
  "Tomado" (marca todos) e "Daqui a 15 min"; e arma o próximo. Qualquer mudança (tela, modelo, backup) e o
  início do app armam de novo. Tocar no aviso abre a aba (`Ask.OpenMeds`).
- **O modelo:** vê `REMÉDIOS:` no contexto (uma linha por remédio, com os horários de hoje e quais foram tomados) e
  responde em `meds: [{id?, name, strength, dose, amount, person, times, every_hours, days, start, end, notes,
  photos, taken, delete}]` (`mind/MedKeeper`). Regra no prompt: remédio nunca vira tarefa; sem horário dito, usa os
  horários que os outros remédios já têm, pra os lembretes chegarem juntos; foto de receita ou caixa vira os
  remédios dela (a foto fica com eles). "Começa hoje" sem hora é a partir de agora; "até dia X" é o dia X inteiro.
- **Tela:** aba Remédios depois de Tarefas: Hoje (os horários do dia, um círculo pra marcar cada um; o de agora ou
  o próximo no acento), os em uso (por pessoa quando há mais de uma, com filtro Todos · Você · Cooper…), os
  terminados dobrados. Cada cartão: foto (ou cápsula na cor da pessoa), dose, horários, o fio do tratamento e
  "faltam N dias". O + abre um remédio novo; `ui/meds/MedScreen` edita tudo à mão (pra quem, dose com toques
  ¼ ½ 1 2, de tantas em tantas horas / horários certos / quando precisar, dias, começo e fim, como tomar). A aba
  Hoje mostra os remédios do dia no topo; a resposta da Home mostra o cartão do remédio criado ou mudado.
- **Doses (1.62.0):** cada cartão mostra as doses como bolinhas (`Doses.course`, `DoseDots`): o tratamento inteiro
  agrupado por dia quando tem fim (até 60 doses), senão as de hoje — cheias as dadas, anel na cor da pessoa as que
  vêm, anel cinza as que passaram sem marcar; "8 de 21 doses". Pela fala: `taken_at` (deu numa hora: vai pro
  horário mais perto daquele dia, `takenAt` = a hora dita), `taken_count` (as últimas N, olhando pra trás até antes
  do começo — o começo recua pra elas aparecerem); de tantas em tantas horas dado fora do horário, o modelo manda os
  `times` novos a partir dali. O contexto diz "doses: X de Y dadas".

## Revisão geral (1.68.0)

- Tarefas: categoria com o nome de um grupo ("Feitas", "Sem categoria") continua no seu grupo (marca invisível no
  rótulo; antes dobrava a chave da lista). Dentro da tarefa, a pílula "Feita" marca/desmarca.
- Alarmes rearmados também quando o relógio ou o fuso muda (`RearmReceiver`: TIME_SET, TIMEZONE_CHANGED).
- Hoje: logo depois da meia-noite as doses do fim da noite de ontem seguem por perto (`Today.lastNight`). O "Hoje"
  da Home conta também as doses pendentes das últimas 2 h (`dosesDue`). A busca acha remédios (`medsFound`).
- Remédios: "Primeira dose" mostra a hora em que começou; os toques ¼ ½ 1 2 só pra dose em unidades. O cartão de
  "falta quem vê" não diz "falta pouco pra começar" (o botão não está travado).

## Hoje por hora (1.67.0)

- No Hoje, as tarefas de hoje com hora (o lembrete de hoje, ou o prazo com hora — `todayTime`) ficam em "Pra hoje" em
  ordem de horário, a hora à esquerda do cartão (`Clock` no `EntryCard`, como os remédios): a da vez no acento com
  "agora"/"próximo" (até 90 min depois da hora, sem marcar), as que passaram mais apagadas. As de hoje sem hora vão
  em "Ao longo do dia". Atrasadas, Em andamento e Feitas hoje seguem iguais.

## Quem vê (1.66.0)

- Três trabalhos separados: quem ouve (transcreve), **quem vê** (diz o que a foto mostra e o que é um documento) e
  quem pensa — cada um o Novelo ou a API dela (`Job.SEE`, chaves `see_by`, `see_api_*`; provedor, chave e modelo
  próprios; "usar a mesma chave" de qualquer outro trabalho do mesmo provedor).
- `mind/Seeing` (em `FileAbout.kt`) é o `About` do Mind: Novelo → Omni no celular; API → a foto (ou a 1ª página do
  documento sem texto) vai pro modelo dela com o mesmo pedido; falha não diz nada (o texto lido no celular segue).
- Ajustes › Inteligência: linha "Quem vê"; o modelo do celular aparece quando ouve ou vê pelo Novelo ("Ouvido e olhos
  do Novelo"). Primeiros passos: "Quem vai ver suas fotos e documentos?" só quando a API ouve. Home: faltando quem
  vê, o cartão diz (`Missing.SEE`, `locks = false`) e o botão não trava. A busca por sentido é do celular (1.74.0).
- Junto (1.66.0): dose futura não é marcada ("vou dar às 10" é horário; `taken_at` adiante de agora é ignorado), e o
  Hoje mostra só os horários de remédio das últimas 3 horas (2 até a 1.75; `MEDS_BACK_MS`) e o próximo (`nearTimes`); a tarefa com hora segue 2 horas antes de ir pra Atrasadas (`NEAR_BACK_MS`); o dia inteiro fica em Remédios.

## Abas (1.64.0)

- Ordem padrão: Hoje, Tarefas, Diário, Notas, Remédios, Galeria (`TabOrder.DEFAULT`, em `ui/library/LibraryScreen.kt`).
- Ajustes › Abas (`ui/settings/TabsSection.kt`): lista arrastável (`ReorderableColumn`; segurar a linha ou pegar
  pelos pontinhos) e um olho por aba pra esconder/mostrar; a última visível não esconde. Guardado em `tab_order` e
  `tabs_hidden` (chaves `today,tasks,…`); aba nova que não estava na ordem dela entra no fim. Pedir uma aba
  escondida (o "Hoje" da Home, o aviso de remédio) abre a primeira visível.

## Lançar versão

Igual ao FreeSong: bump de `versionCode`/`versionName` → commit → branch + PR + merge → na main limpa
`tools/release.sh -n $'- novidade'`. O script confere git, versão, pacote e o certificado
(SHA-256 `428becff…1d4858`, chave em `~/keystores/novelo-release.jks`), publica e só diz `published`
quando `/releases/latest` bate. Notas = o texto da tela "Nova versão" no celular.

A chave mudou na 1.73.0: a de antes (`f538e500…48bffc`) se perdeu com a máquina de build. O Android não instala
a 1.73.0 por cima da 1.72.0 ou anterior (o "Atualizar" termina em `CONFLICT`): quem tem a versão antiga desinstala
e instala a APK da release, com os dados pelo backup. Com a chave nova o `ANDROID_ID` também muda, então pro
servidor é um aparelho novo; o certificado aceito na verificação do aparelho (`app_cert_sha256`, no painel)
passa a ser o novo. A keystore e a senha (`~/keystores/novelo-keystore.properties`) precisam de cópia fora
desta máquina.

O botão "Atualizar" baixa a versão nova com o app segurando um serviço em primeiro plano (`update/UpdateService`,
dataSync, progresso numa notificação silenciosa, CPU acordada até 20 min): minimizado ou com a tela apagada, o
Android congelava o app e o download caía no meio ("A conexão caiu"). Liga só durante o download
(`Updates.keepAlive`); a instalação é a tela do Android, de volta no app.

## Testes

`./gradlew :app:testDebugUnitTest`: Recall, Brain, Keeper, o caminho inteiro do Mind com motores falsos,
Api contra MockWebServer, Wav/Pieces, o atualizador (copiado do FreeSong) e `ScreensTest`: o app
real com a API num MockWebServer, que salva os prints de cada tela em `app/build/novelo-shots`.

## Rodada de correções (1.84.1)

- **Atualizador**: "Tentar de novo" tocado logo depois de uma falha era ignorado (o trabalho que falhou
  ainda terminava): uma falha libera na hora (`Updates.update`). Era o `aCorruptedDownloadIsThrownAwayAndSaysSo`
  que "falhava sob carga".
- **Backup do Android**: as notas só vão pra nuvem com a cópia cifrada pela trava de tela
  (`disableIfNoEncryptionCapabilities` em `data_extraction_rules.xml`).
- `ScreensTest.aReminderThatComesBackSetByHand` falhava à noite: o lembrete padrão já é amanhã, e o
  teste achava que o dia marcado era hoje. Agora lê o dia do lembrete.
