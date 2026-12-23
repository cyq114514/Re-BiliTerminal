"""Read raw unmodified lint reports locally; export counts, cryptographic signatures and hashes only."""
import collections
import hashlib
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

def require(ok, why):
    if not ok:
        raise ValueError(why)

def absolute_path(p):
    # Linux Git and lint paths only; reject aliases and escapes instead of guessing.
    require(isinstance(p, str) and p.startswith('/') and chr(92) not in p
            and not any(ord(c)<32 for c in p) and all(part not in ('', '.', '..') for part in p.split('/')[1:]),
            'not an exact absolute path')
    return p

def location(p, root):
    absolute_path(root)
    absolute_path(p)
    require(p != root, 'location points to checkout root')
    prefix = root + '/'
    # Project entries have no leading slash. Keep all external dependency paths verbatim.
    return p[len(prefix):] if p.startswith(prefix) else p

def read_report(path, root_path):
    data = path.read_bytes()
    root = ET.fromstring(data)
    require(root.tag == 'issues' and root.get('by') and root.get('format') == '6', 'invalid lint report')
    counts = collections.Counter()
    sigs = {'error': collections.Counter(), 'warning': collections.Counter()}
    for issue in root.findall('issue'):
        severity, issue_id, msg = (issue.get(k) for k in ('severity','id','message'))
        where = [location(node.get('file',''), root_path) for node in issue.findall('location')]
        require(severity in ('Fatal','Error','Warning','Information','Ignore') and issue_id and msg and where, 'unexpected lint entry')
        counts[severity] += 1
        bucket = 'error' if severity in ('Error','Fatal') else ('warning' if severity == 'Warning' else None)
        if bucket:
            sign = [severity,issue_id,msg,where,issue.get('errorLine1','').strip()]
            ident = hashlib.sha256(json.dumps(sign,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
            sigs[bucket][ident]+=1
    require(counts['Warning'] > 0, 'missing complete lint warning inventory')
    return dict(sha256=hashlib.sha256(data).hexdigest(),by=root.get('by'),counts=dict(counts),
                signatures={k:dict(sorted(v.items())) for k,v in sigs.items()}),sigs

def compare(base, candidate, exits, expected, roots, receipt=None):
    a,aa=read_report(base,roots[0]); b,bb=read_report(candidate,roots[1])
    new_warnings=sum((bb['warning']-aa['warning']).values())
    if receipt is not None:
        receipt.write_text(json.dumps({'baseline':a, 'candidate':b, 'exits':exits,
                           'required_baseline_errors':dict(sorted(expected.items())),
                           'scope':'Inventory only; do not infer PASS from this diagnostic.'},sort_keys=True)+chr(10))
    require(exits == [1,0], 'baseline must fail its known debt; candidate lint itself must succeed')
    require(a['by']==b['by'] and a['by']=='lint 8.10.0','lint tool mismatch')
    require(aa['error']==collections.Counter(expected) and sum(aa['error'].values())==28, 'baseline no longer has exactly the reviewed 28 restricted API errors')
    require(not bb['error'] and new_warnings==0, 'new candidate lint error or warning')
    return {'baseline':a,'candidate':b,'base_exit':exits[0],'candidate_exit':exits[1],'delta_new_warnings':new_warnings,
            'delta_removed_warnings':sum((aa['warning']-bb['warning']).values()),'reviewed_baseline_errors':28}
if __name__=='__main__':
    m=Path(sys.argv[1]); out=Path(sys.argv[2])
    expected=json.loads((Path(__file__).parent/'reviewed-restricted-signatures.json').read_text())
    roots=[(m/(s+'.root')).read_text().strip() for s in ('base','candidate')]
    require(roots[0]==roots[1] and roots[0]==str(m/'code'), 'both arms must report same controlled Git checkout root')
    r=compare(m/'base.xml',m/'candidate.xml',[int((m/(s+'.exit')).read_text()) for s in ('base','candidate')],expected,
              roots,out.with_name('lint-inventory.json'))
    out.write_text(json.dumps(r,indent=2)+'\n')
    print('Full lint:',r['baseline']['counts'],'->',r['candidate']['counts'],'(base exit 1; candidate exit 0)')
