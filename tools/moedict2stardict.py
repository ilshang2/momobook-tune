"""萌典（教育部重編國語辭典修訂本）JSON → StarDict（給 KOReader）。
用法：python -I moedict2stardict.py <dict-revised.json.xz> <輸出資料夾>
資料授權 CC BY-ND 3.0 TW（教育部），只供自己裝置使用，不要散布轉好的檔案。
"""
import html, json, lzma, os, re, struct, sys

src, out = sys.argv[1], sys.argv[2]
data = json.loads(lzma.open(src).read())

PUA = re.compile(r'\{\[[0-9a-f]{4}\]\}')     # 萌典用 {[xxxx]} 表示電腦打不出來的字
TYPES = {'名': '名', '動': '動', '形': '形', '副': '副', '介': '介', '代': '代', '助': '助', '連': '連', '歎': '歎', '綴': '綴', '狀': '狀'}

def clean(s):
    return html.escape(PUA.sub('□', s or '').replace('`', '').replace('~', ''))

entries = {}
for e in data:
    title = PUA.sub('', e.get('title', '')).replace('`', '').replace('~', '').strip()
    if not title:
        continue
    parts = []
    for h in e.get('heteronyms', []):
        head = []
        if h.get('bopomofo'): head.append(clean(h['bopomofo']))
        if h.get('pinyin'): head.append(clean(h['pinyin']))
        if head: parts.append('<p><b>' + '　'.join(head) + '</b></p>')
        cur, items = None, []
        for d in h.get('definitions', []):
            ty = d.get('type', '')
            if ty != cur and ty:
                if items: parts.append('<ol>' + ''.join(items) + '</ol>'); items = []
                parts.append('<p>〔' + clean(ty) + '〕</p>')
                cur = ty
            li = clean(d.get('def', ''))
            for k in ('example', 'quote'):
                for x in d.get(k, []) or []:
                    li += '<br/><i>' + clean(x) + '</i>'
            for x in d.get('link', []) or []:
                li += '<br/>' + clean(x)
            items.append('<li>' + li + '</li>')
        if items: parts.append('<ol>' + ''.join(items) + '</ol>')
    if parts:
        entries.setdefault(title, []).append(''.join(parts))

def key(w):
    b = w.encode('utf-8')
    return (b.lower(), b)          # StarDict：g_ascii_strcasecmp，再依位元組

os.makedirs(out, exist_ok=True)
base = os.path.join(out, 'moedict')
idx = bytearray(); off = 0
with open(base + '.dict', 'wb') as f:
    for w in sorted(entries, key=key):
        body = '<hr/>'.join(entries[w]).encode('utf-8')
        f.write(body)
        idx += w.encode('utf-8') + b'\0' + struct.pack('>II', off, len(body))
        off += len(body)
open(base + '.idx', 'wb').write(idx)
with open(base + '.ifo', 'w', encoding='utf-8', newline='\n') as f:
    f.write('StarDict\'s dict ifo file\nversion=2.4.2\n'
            f'wordcount={len(entries)}\nidxfilesize={len(idx)}\n'
            'bookname=萌典（教育部重編國語辭典修訂本）\nsametypesequence=h\n'
            'description=資料來源：教育部《重編國語辭典修訂本》，萌典 g0v/moedict-data 整理；CC BY-ND 3.0 TW，僅供個人使用。\n')
print(len(entries), 'entries', off, 'bytes')
