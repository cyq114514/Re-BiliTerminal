"""Print only rule, severity, line, controlled repository path and fingerprint, from actual lint diagnostics."""
from collections import Counter
from pathlib import Path
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
from compare_lint import location, read_report, require

def public_loc(p):
    return p if re.fullmatch(r'(?:app|scripts|gradle)/[0-9A-Za-z_./@+-]{1,500}',p) else '<external-or-unlisted>'

def decode(path,root):
    _,sigs=read_report(path,root)
    expected=sigs['warning']+sigs['error']
    table={}
    counts=Counter()
    for i in ET.fromstring(path.read_bytes()).findall('issue'):
        s=i.get('severity')
        if s not in ('Warning','Error','Fatal'):continue
        k=i.get('id')
        require(re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,100}',k),'invalid lint issue id')
        locations=i.findall('location')
        paths=[location(l.get('file'),root) for l in locations]
        ident=[s,k,i.get('message'),paths,i.get('errorLine1','').strip()]
        fp=hashlib.sha256(json.dumps(ident,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
        counts[fp]+=1
        rows=[{'path':public_loc(p),'line':int(l.get('line','0'))} for p,l in zip(paths,locations)]
        table.setdefault(fp,{'id':k,'severity':s,'locations':[]})['locations'].append(rows)
    require(expected==counts,'safe report does not cover all expected diagnostics')
    return counts,table

def run(tmp,receipt):
    roots=[(tmp/(s+'.root')).read_text().strip() for s in ('base','candidate')]
    require(roots[0]==roots[1]==str(tmp/'code'),'not controlled Git roots')
    a,at=decode(tmp/'base.xml',roots[0]); b,bt=decode(tmp/'candidate.xml',roots[1])
    def diff(counts,table):return [{**table[k],'sha256':k,'difference_count':n} for k,n in sorted(counts.items())]
    result={'base_sha':hashlib.sha256((tmp/'base.xml').read_bytes()).hexdigest(),
            'candidate_sha':hashlib.sha256((tmp/'candidate.xml').read_bytes()).hexdigest(),
            'conditions':'one online dependency warmup, two measured --offline arms, same fresh Git path and restored Gradle/Android user homes',
            'added':diff(b-a,bt),'removed':diff(a-b,at)}
    receipt.write_text(json.dumps(result,indent=2)+'\n')
    print('Total positive fingerprint deltas:',len(result['added']),'(see sanitized artifact).')
if __name__=='__main__':run(Path(sys.argv[1]),Path(sys.argv[2]))
