import xml.etree.ElementTree as ET, json, glob, os, sys
import pathlib; res=str(pathlib.Path(__file__).resolve().parent.parent/'app/src/main/res')
out={}
kinds=set()
for f in sorted(glob.glob(res+'/values/*.xml')):
    b=os.path.basename(f)
    if b in('colors.xml','themes.xml'): continue
    root=ET.parse(f).getroot()
    d={}
    for e in root:
        kinds.add(e.tag)
        if e.get('translatable')=='false': continue
        if e.tag=='string': d[e.get('name')]=e.text or ''
        elif e.tag=='plurals': d[e.get('name')]={i.get('quantity'):i.text for i in e}
        elif e.tag=='string-array': d[e.get('name')]=[i.text for i in e]
    out[b]=d
print(kinds, sum(len(v) for v in out.values()))
json.dump(out,open(pathlib.Path(__file__).parent/'en.json','w'),ensure_ascii=False,indent=0)
