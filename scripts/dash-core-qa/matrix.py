#!/usr/bin/env python3
"""Four-route DASH comparison. Input is an allow-listed *sanitized* projection, not app logs."""
import argparse, collections, hashlib, json, math, random, re, statistics, sys
ARMS=('re-old','re-indexed','classic-port','classic-original')
SCOPE=('fixture-host','fixture-android','bili-device')
CORE=('actual_qn','width','height','video_sha','audio_sha','video_codec','audio_codec',
      'device_id','net_id','position_ms','source_scope','decoder','renderer')
TIMES=('frame_ms','video_ttfb_ms','audio_ttfb_ms','dns_ms','tcp_ms','tls_ms','redirect_ms',
       'range_count','redirect_count','bytes_pre_frame','upstream_Bps','av_buffer_ms','seek_frame_ms',
       'rss_kib','cpu_ms','energy_mwh','rebuffer_ms','audio_buffer_ms','video_buffer_ms')
CATEGORICAL=('video_codec','audio_codec','decoder','renderer','state_method')
EVT_EXTRA=('status','failure_class','apk_sha','frame_method','seek_frame_method','warmup_verified','audio_progress','video_progress','hop_observation','range_observation','energy_method','remaining_unknown')
KEYS=('id','arm','qn','state','rep')+CORE+TIMES+EVT_EXTRA+('state_method',)
def check(c,s):
    if not c: raise ValueError(s)
def pctl(xs,f):
    return sorted(xs)[max(0,math.ceil(len(xs)*f)-1)]
def plan(qs=(64,80,112), reps=10, seed=6874):
    check(len(set(qs))==len(qs) and all(isinstance(q,int) and q>0 for q in qs),'quality tiers')
    check(reps >= 10,'need at least 10 repetitions')
    rng=random.Random(seed); blocks=[(q,t,r) for r in range(1,reps+1) for q in qs for t in ('cold','warm')]
    rng.shuffle(blocks); out=[]
    for q,t,r in blocks:
        arms=list(ARMS); rng.shuffle(arms)
        for arm in arms:
            out.append(dict(id=f'{q}-{t}-{r:02}-{arm}', arm=arm, qn=q, state=t, rep=r))
    return out
def valid_hash(h):
    return type(h)==str and re.fullmatch('[a-f0-9]{64}',h)!=None
def number(x):
    return type(x) in (int,float) and math.isfinite(x) and x>=0
def validate(row, expected,scope):
    check(type(row)==dict and not (set(row)-set(KEYS)), 'unexpected fields; do not feed private raw logs')
    check(all(row.get(k)==v for k,v in expected.items()),'plan mismatch')
    check(row.get('source_scope')==scope,'mixed evidence scopes')
    check(row.get('status') in ('passed','failed','blocked','not-run'),'unknown outcome')
    check(not set(row) & {'url','headers','cookie','token'},'unsafe input')
    # Do not echo any user-supplied free text in console output.
    if row['status']!='passed':
        check(re.fullmatch('[a-zA-Z0-9_-]{1,64}',str(row.get('failure_class',''))),'failure code required')
        return
    check(valid_hash(row.get('apk_sha')),'artifact identity missing')
    check(valid_hash(row.get('video_sha')) and valid_hash(row.get('audio_sha')),'same elementary byte stream unproven')
    check(valid_hash(row.get('device_id')) and valid_hash(row.get('net_id')),'device/network opaque hashes missing')
    check(row.get('actual_qn')==row['qn'] and row.get('width',0)>0 and row.get('height',0)>0,'actual tier/size mismatch')
    check(all(type(row.get(k))==str and re.fullmatch('[a-zA-Z0-9_.-]{1,64}',row[k]) for k in CATEGORICAL),'invalid identifiers')
    check(row.get('position_ms',-1)>=0 and row.get('position_ms') is not None,'position missing')
    check(row.get('state_method')==('new-process-empty-media' if row['state']=='cold' else 'same-process-primed'),'cache state unproven')
    check(row['state']=='cold' or row.get('warmup_verified') is True,'missing per-arm warm priming')
    allowed=('host-frame-hash',) if scope=='fixture-host' else ('screen-roi','surface-pixel','texture-bitmap','pixelcopy','presentation-capture')
    check(row.get('frame_method') in allowed and row.get('seek_frame_method') in allowed,'callbacks or audio clock alone are not pixels')
    check(row.get('audio_progress') is True and row.get('video_progress') is True,'both tracks must advance')
    check(all(k in row and (row[k] is None or number(row[k])) for k in TIMES),'metric missing/invalid; report unsupported as null')
    check(number(row['frame_ms']) and number(row['seek_frame_ms']),'visible start/seek missing')
    check(all(row[k] is None or row[k]>0 for k in ('frame_ms','seek_frame_ms')),'zero frame timings invalid')
    check(row.get('hop_observation') in ('all-hops','unknown') and row.get('range_observation') in ('all-requests','unknown'),'network observation missing')
    if row.get('hop_observation')!='all-hops': check(row['redirect_count'] is None and row['redirect_ms'] is None,'unseen 302s are unknown, not zero')
    if row.get('range_observation')!='all-requests': check(row['range_count'] is None,'unseen range count is unknown')
    check(row.get('energy_method') in ('external-meter','none'),'unknown energy method')
    if row['energy_mwh'] is not None: check(scope=='bili-device' and row['energy_method']=='external-meter','do not infer device energy from CPU/emulator')
def analyze(rows, qs=(64,80,112), reps=10, scope='bili-device'):
    planned={r['id']:r for r in plan(qs,reps)}; seen={}; outcome=collections.Counter(); blocks=collections.defaultdict(dict)
    for r in rows:
        rid=r.get('id'); check(rid in planned and rid not in seen,'unplanned/duplicate row')
        validate(r,planned[rid],scope);seen[rid]=r;outcome[r['status']]+=1
        blocks[(r['qn'],r['state'],r['rep'])][r['arm']]=r
    outcome['not-submitted']=len(planned)-len(seen)
    comparable=collections.defaultdict(list); mismatched=0
    for (q,t,_),g in blocks.items():
        if set(g)!=set(ARMS) or not all(r['status']=='passed' for r in g.values()): continue
        if len({tuple(r.get(k) for k in CORE) for r in g.values()})!=1:
            mismatched+=1;continue
        comparable[(q,t)].append(g)
    out={'scope':scope,'total':len(planned),'outcomes':dict(outcome),'pair_mismatches':mismatched,'strata':[]}
    for q in qs:
        for state in ('cold','warm'):
            gs=comparable[(q,state)]; item={'qn':q,'state':state,'paired_passes':len(gs),'required':reps,'eligible':len(gs)==reps}
            if item['eligible']:
                item['metrics']={}
                for metric in TIMES:
                    by={a:[g[a][metric] for g in gs] for a in ARMS}
                    item['metrics'][metric]={a:({'p50':statistics.median(xs),'p90':pctl(xs,.9)} if all(x is not None for x in xs) else None) for a,xs in by.items()}
                    if all(g['re-indexed'][metric] is not None and g['re-old'][metric] is not None for g in gs):
                        item['metrics'][metric]['paired_new_minus_old_p50']=statistics.median([g['re-indexed'][metric]-g['re-old'][metric] for g in gs])
            out['strata'].append(item)
    out['complete']=not mismatched and all(r['eligible'] for r in out['strata'])
    return out
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('mode',choices=['plan','report']);p.add_argument('--input');p.add_argument('--scope',choices=SCOPE,default='bili-device');p.add_argument('--qn',type=int,nargs='+',default=[64,80,112]);p.add_argument('--reps',type=int,default=10)
    a=p.parse_args()
    try:
        if a.mode=='plan':
            for r in plan(a.qn,a.reps): print(json.dumps(r,sort_keys=True))
        else:
            if not a.input:p.error('supply sanitized input')
            with open(a.input) as f: report=analyze([json.loads(l) for l in f if l.strip()],a.qn,a.reps,a.scope)
            print(json.dumps(report,indent=2)); sys.exit(0 if report['complete'] else 2)
    except (ValueError,TypeError,KeyError) as e:
        print('Invalid row or plan; verify sanitized schema.', file=sys.stderr); sys.exit(3)
