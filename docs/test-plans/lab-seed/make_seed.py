import zipfile, re, json, random, posixpath, sys
from html.parser import HTMLParser
from xml.etree import ElementTree as ET

class Texts(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True); self.skip=0; self.nodes=[]; self.para=0; self.body=False
    def handle_starttag(self, tag, attrs):
        if tag=='body': self.body=True
        if tag in ('script','style','head'): self.skip+=1
        if tag=='p': self.para+=1
    def handle_endtag(self, tag):
        if tag in ('script','style','head'): self.skip-=1
        if tag=='p': self.para-=1
    def handle_data(self, d):
        # Mirror TextIndex: every text node under <body>, minus script/style.
        if self.body and not self.skip: self.nodes.append((d, self.para>0))

def spine(z):
    c=ET.fromstring(z.read('META-INF/container.xml'))
    opf=c.find('.//{urn:oasis:names:tc:opendocument:xmlns:container}rootfile').get('full-path')
    o=ET.fromstring(z.read(opf)); ns={'o':'http://www.idpf.org/2007/opf'}
    items={i.get('id'):i.get('href') for i in o.findall('.//o:manifest/o:item',ns)}
    base=posixpath.dirname(opf)
    title=o.find('.//{http://purl.org/dc/elements/1.1/}title').text
    return title,[posixpath.normpath(posixpath.join(base,items[r.get('idref')])) for r in o.findall('.//o:spine/o:itemref',ns)]

PLAN=['highlight','note','highlight','sticky','highlight','highlight']
TAGS=[['Favorite Lines'],['Questions'],['Themes'],[],['Favorite Lines','Themes'],['Research']]
random.seed(7)
out={'generation':2,'books':[]}
for name in sys.argv[1:]:
    z=zipfile.ZipFile(name); title,hrefs=spine(z)
    sections=[]
    for i,h in enumerate(hrefs):
        p=Texts(); p.feed(z.read(h).decode('utf-8','replace'))
        full=''.join(d for d,_ in p.nodes)
        if len(full)>4000: sections.append((i,full,p.nodes))
    picks=[sections[int(k*(len(sections)-1)/(len(PLAN)-1))] for k in range(len(PLAN))]
    anns=[]
    for n,(kind,(index,full,nodes)) in enumerate(zip(PLAN,picks)):
        quote=None
        lines=[l.strip() for d,inp in nodes if inp for l in d.split('\n')]
        random.shuffle(lines)
        for line in lines:
            words=line.split()
            if len(words)<9: continue
            q=' '.join(words[:min(len(words),12)])
            if q in line and full.count(q)==1 and ' ' not in q: quote=q; break
        if not quote: continue
        start=full.index(quote); end=start+len(quote)
        a={'kind':kind,'section':index,'quote':quote,'start':start,'end':end,'prefix':full[max(0,start-48):start],
           'suffix':full[end:end+48],'tags':TAGS[n],'starred':n in (0,4)}
        anns.append(a)
    out['books'].append({'file':name,'title':title,'annotations':anns})
    print(title, [(a['kind'],a['section'],a['quote'][:40]) for a in anns])
json.dump(out,open('seed.json','w'),indent=1,ensure_ascii=False)
