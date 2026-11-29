import json, sys, urllib.request, urllib.parse, os, time
ds, cfg, word, outdir, n = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
os.makedirs(outdir, exist_ok=True)
meta = []
off = 0
while len(meta) < n:
    url = f"https://datasets-server.huggingface.co/search?dataset={ds}&config={cfg}&split=train&query={urllib.parse.quote(word)}&offset={off}&length=20"
    d = {}
    for attempt in range(8):
        try:
            d = json.load(urllib.request.urlopen(url, timeout=90))
        except Exception as e:
            d = {'error': str(e)}
        if 'error' not in d: break
        time.sleep(15)
    rows = d.get('rows', [])
    if not rows: break
    for r in rows:
        row = r['row']
        src = row['audio'][0]['src']
        name = f"{cfg}-{r['row_idx']}.opus"
        p = os.path.join(outdir, name)
        if not os.path.exists(p):
            urllib.request.urlretrieve(src, p)
        meta.append({'file': name, 'text': row['transcript'], 'speaker': row.get('speaker_id')})
        if len(meta) >= n: break
    off += 20
    if len(rows) < 20: break
json.dump(meta, open(os.path.join(outdir, f'{word}.json'), 'w'), ensure_ascii=False, indent=1)
print(len(meta), 'clips')
