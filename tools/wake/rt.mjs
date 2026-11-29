// Speech from gpt-realtime-2.1 voices: one session per voice, one response per line; each kept as 24 kHz PCM16.
import fs from 'node:fs';
import { Config } from '/srv/novelo-server/src/config.js';
const key = new Config('/srv/novelo-server/data/.env', {}).get('FOUNDRY_API_KEY');
const [voice, linesFile, outDir] = process.argv.slice(2);
const lines = fs.readFileSync(linesFile, 'utf8').split('\n').filter(Boolean);
const ws = new WebSocket('wss://latamfoundryai.openai.azure.com/openai/v1/realtime?model=gpt-realtime-2.1', { headers: { 'api-key': key } });
let i = 0; let chunks = []; let usage = { in: 0, out: 0 }; let tries = 0;
// Already there (a run before): skipped.
const have = (name) => { try { return fs.statSync(`${outDir}/${voice}-${name}.pcm`).size > 3000; } catch { return false; } };
const next = () => {
  if (i >= lines.length) { console.log(voice, 'done', JSON.stringify(usage)); ws.close(); return; }
  const [name, text] = lines[i].split('\t');
  if (have(name)) { i++; return next(); }
  chunks = [];
  // Sometimes a very short request comes back without audio: asked again, said a little differently.
  const ask = tries ? `Fale em voz alta, agora: ${text}` : text;
  ws.send(JSON.stringify({ type: 'response.create', response: { conversation: 'none', output_modalities: ['audio'], instructions: ask, input: [] } }));
};
ws.onopen = () => ws.send(JSON.stringify({ type: 'session.update', session: { type: 'realtime', output_modalities: ['audio'], instructions: 'Você é um ator de voz. Diga exatamente e somente o que for pedido, em português do Brasil, sem acrescentar nada.', audio: { output: { voice, format: { type: 'audio/pcm', rate: 24000 } } } } }));
ws.onmessage = (m) => {
  const e = JSON.parse(m.data);
  if (e.type === 'session.updated') next();
  else if (e.type === 'response.output_audio.delta' || e.type === 'response.audio.delta') chunks.push(Buffer.from(e.delta, 'base64'));
  else if (e.type === 'response.done') {
    const u = e.response?.usage; if (u) { usage.in += u.input_tokens || 0; usage.out += u.output_tokens || 0; }
    const name = lines[i].split('\t')[0];
    const audio = Buffer.concat(chunks);
    if (audio.length > 3000 || tries >= 3) {
      if (audio.length > 3000) fs.writeFileSync(`${outDir}/${voice}-${name}.pcm`, audio);
      i++; tries = 0;
    } else tries++;
    next();
  } else if (e.type === 'error') { console.log('error', JSON.stringify(e.error)); }
};
ws.onclose = () => process.exit(0);
setTimeout(() => { console.log('timeout at', i); process.exit(1); }, 600000);
