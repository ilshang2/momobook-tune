# SPDX-License-Identifier: Apache-2.0
"""由 android/app/src/main/assets/compat.json 產生 docs/COMPAT.md（同一份資料，不要手改 md）。
用法：python -I tools/compat_md.py          產生
      python -I tools/compat_md.py --check  只檢查資料格式與 md 是否一致（不一致時結束碼 1）
"""
import json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'compat.json')
OUT = os.path.join(ROOT, 'docs', 'COMPAT.md')
ANDROID = {18: '4.3', 21: '5.0', 23: '6.0', 24: '7.0', 25: '7.1', 26: '8.0', 27: '8.1', 28: '9', 29: '10', 30: '11',
           31: '12', 32: '12L', 33: '13', 34: '14', 35: '15', 36: '16'}
STATUS = ('實測', '他人回報', '僅文件')


def check(d):
    bad, seen = [], set()
    for a in d['apps']:
        p = a['package']
        if not re.fullmatch(r'[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+', p): bad.append(p + '：套件名格式不對')
        if p in seen: bad.append(p + '：重複')
        seen.add(p)
        if a['minSdk'] and a['minSdk'] not in ANDROID: bad.append(p + '：minSdk 不認得')
        if a['status'] not in STATUS: bad.append(p + '：狀態不認得')
        if not a['sources']: bad.append(p + '：沒有來源')
        for s in a['sources']:
            if not s['url'].startswith('https://'): bad.append(p + '：來源網址要用 https')
            if not re.fullmatch(r'\d{4}-\d\d-\d\d', s['date']): bad.append(p + '：查證日期格式不對')
        for i in a['issues']:
            if not i['problem'] or not i['fix']: bad.append(p + '：問題或解法是空的')
    return bad


def cell(s):
    return str(s).replace('|', '\\|').replace('\n', ' ')


def render(d):
    o = ['# 閱讀 App 相容表', '',
         '<!-- 由 tools/compat_md.py 從 android/app/src/main/assets/compat.json 產生，請改 json，不要直接改這份。 -->', '',
         '對象：' + d['device'] + '。最後查證：' + d['checked'] + '。App 的「系統健康」頁用同一份資料比對已安裝的版本。',
         'momotune 只提醒，不下載、也不降版。', '',
         '狀態：**實測**＝本專案在實機用過；**他人回報**＝其他改機者的公開紀錄；**僅文件**＝只查過官方或商店頁，不代表能用。「未知」就是沒查到，不要當成沒問題。', '',
         '| App | 套件名 | 最低 Android | 商店版本 | 已知可用版本 | 狀態 |', '|---|---|---|---|---|---|']
    for a in d['apps']:
        o.append('| ' + ' | '.join(cell(x) for x in (
            a['name'], '`' + a['package'] + '`', ANDROID.get(a['minSdk'], '未知'),
            a['storeVersion'] or '未知', a['knownGood'] or '未知', a['status'])) + ' |')
    o += ['', '## 已知問題、備註與來源', '']
    for a in d['apps']:
        o += ['### ' + a['name'], '']
        for i in a['issues']:
            o.append('- **問題**：' + i['problem'] + '。**解法**：' + i['fix'] + '。')
        if not a['issues']: o.append('- 已知問題：沒有查到（未知）。')
        if a['note']: o.append('- 備註：' + a['note'])
        o.append('- 來源：' + '、'.join('<' + s['url'] + '>（' + s['date'] + '）' for s in a['sources']))
        o.append('')
    return '\n'.join(o).rstrip() + '\n'


def main():
    with open(SRC, encoding='utf-8') as f: d = json.load(f)
    bad = check(d)
    if bad: sys.exit('\n'.join(bad))
    md = render(d)
    if '--check' in sys.argv:
        with open(OUT, encoding='utf-8') as f: cur = f.read()
        if cur != md: sys.exit('docs/COMPAT.md 與 compat.json 不一致，請執行 python -I tools/compat_md.py')
        print('OK：' + str(len(d['apps'])) + ' 個 App，COMPAT.md 與 compat.json 一致')
        return
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f: f.write(md)
    print('已產生 ' + OUT)


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'): sys.stdout.reconfigure(encoding='utf-8')
    if hasattr(sys.stderr, 'reconfigure'): sys.stderr.reconfigure(encoding='utf-8')
    main()
