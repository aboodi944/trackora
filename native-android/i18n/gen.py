import json, re, sys, os
from xml.sax.saxutils import escape
lang=sys.argv[1]
import pathlib; res=str(pathlib.Path(__file__).resolve().parent.parent/'app/src/main/res')
en=json.load(open(pathlib.Path(__file__).parent/'en.json'))
tr={}
for line in open(pathlib.Path(__file__).parent/f'{lang}.tsv',encoding='utf-8'):
    line=line.rstrip('\n')
    if not line.strip() or line.startswith('##'): continue
    k,_,v=line.partition('\t')
    if k in tr: sys.exit(f'duplicate {k}')
    tr[k.strip()]=v
ph=re.compile(r'%(?:\d+\$)?[sdf]|%%')
errs=[]
allkeys={k for f in en.values() for k in f}
for k in sorted(set(tr)-allkeys): errs.append(f'extra {k}')
for f,d in en.items():
    for k,v in d.items():
        if k not in tr: errs.append(f'missing {k}'); continue
        t=tr[k]
        if not t.strip(): errs.append(f'empty {k}')
        if sorted(ph.findall(v))!=sorted(ph.findall(t)): errs.append(f'placeholder {k}: {ph.findall(v)} vs {ph.findall(t)}')
        if v.count('\\n')!=t.count('\\n'): errs.append(f'newline {k}')
if errs: print('\n'.join(errs)); sys.exit(1)
def android(t):
    t=t.replace("\\'","'").replace('\\"','"')
    t=escape(t).replace("'","\\'").replace('"','\\"')
    if t[:1] in '@?': t='\\'+t
    return t
os.makedirs(f'{res}/values-{lang}',exist_ok=True)
for f,d in en.items():
    out=['<?xml version="1.0" encoding="utf-8"?>','<resources>']
    for k in d: out.append(f'    <string name="{k}">{android(tr[k])}</string>')
    out.append('</resources>\n')
    open(f'{res}/values-{lang}/{f}','w',encoding='utf-8').write('\n'.join(out))
print(lang,'ok',len(tr))
