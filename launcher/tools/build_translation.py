"""Builds values-<lang>/strings.xml from translations/<lang>.txt (name=text lines; plurals as name#quantity=text).
Checks every name exists in English and keeps the same placeholders, then writes the XML with Android escaping.
Usage, from launcher/app/src/main/res: python ../../../../tools/build_translation.py values/strings.xml ../../../../translations/es.txt values-es/strings.xml
"""
import sys, re, xml.etree.ElementTree as E
from xml.sax.saxutils import escape
src, lang_txt, out = sys.argv[1], sys.argv[2], sys.argv[3]
root = E.parse(src).getroot()
en = {}
order = []
for el in root:
    n = el.get('name')
    if el.tag == 'string':
        en[n] = ''.join(el.itertext()); order.append((n, None))
    else:
        for it in el:
            en[f"{n}#{it.get('quantity')}"] = ''.join(it.itertext())
        order.append((n, 'plurals'))
tr = {}
for line in open(lang_txt, encoding='utf-8'):
    line = line.rstrip('\n')
    if not line or '=' not in line: continue
    k, v = line.split('=', 1)
    if k in tr: sys.exit(f"duplicate {k}")
    tr[k] = v
ph = re.compile(r'%(\d\$)?[sd]|%%|\\n')
errors = []
for k, v in tr.items():
    base = k.split('#')[0]
    ek = k if k in en else (base + '#other' if '#' in k else None)
    if ek not in en: errors.append(f"unknown {k}"); continue
    a = sorted(re.findall(r'%\d\$[sd]|%[sd]|%%|\\n', en[ek])); b = sorted(re.findall(r'%\d\$[sd]|%[sd]|%%|\\n', v))
    if a != b: errors.append(f"placeholders {k}: {a} vs {b}")
missing = [k for k in en if k not in tr and not k.startswith(('app_name', 'brand_name'))]
if errors: sys.exit("\n".join(errors))
def enc(v):
    v = v.replace("\\'", "'").replace('\\"', '"')
    v = escape(v).replace("'", "\\'").replace('"', '\\"')
    if v.startswith('@') or v.startswith('?'): v = '\\' + v
    return v
lines = ['<?xml version="1.0" encoding="utf-8"?>', '<!-- Machine-drafted translation, not yet reviewed by a native speaker. Built by launcher/tools/build_translation.py from launcher/translations/LANG.txt. -->', '<resources>']
for n, kind in order:
    if kind is None:
        if n in tr: lines.append(f'    <string name="{n}">{enc(tr[n])}</string>')
    else:
        qs = [(k.split('#')[1], v) for k, v in tr.items() if k.split('#')[0] == n]
        if qs:
            lines.append(f'    <plurals name="{n}">')
            for q, v in qs: lines.append(f'        <item quantity="{q}">{enc(v)}</item>')
            lines.append('    </plurals>')
lines.append('</resources>')
import os; os.makedirs(os.path.dirname(out), exist_ok=True)
open(out, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print(f"{len(tr)} entries written; {len(missing)} English entries not translated: {missing[:10]}")
