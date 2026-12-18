"""One-to-one event matching, noise stress test and synthetic overlap check."""
from acoustics import ROOT,MODEL,DEV,TEST,records,read,augment
from audio_only import analyze,load_models
import joblib,json
import numpy as np
from collections import Counter

def metrics(rows,clf):
    counts=Counter(); predictions={}
    types=('actuation','inhale_start','inhale_end','exhale_start','exhale_end')
    for name,x,ann in rows:
        output=analyze(x,clf)
        predictions[name]=output
        for kind in types:
            cls='Drug' if kind=='actuation' else kind.split('_')[0].capitalize()
            ref=sorted((b if kind.endswith('end') else a)/8 for a,b,c in ann if c==cls)
            pred=[r['t_ms'] for r in output['events'] if r['type']==kind]
            counts[kind,'ref']+=len(ref); counts[kind,'pred']+=len(pred)
            while ref and pred:
                if abs(ref[0]-pred[0])<=150:
                    counts[kind,'tp']+=1
                    ref.pop(0);pred.pop(0)
                elif ref[0]<pred[0]: ref.pop(0)
                else: pred.pop(0)
    stats={}
    for k in types:
        n,p,h=[counts[k,t] for t in ['ref','pred','tp']]
        stats[k]=dict(matches=h,references=n,predicted=p,recall=round(h/n,4) if n else None,
                      precision=round(h/p,4) if p else None)
    return stats,predictions

if __name__=='__main__':
    clf=load_models()
    rng=np.random.default_rng(2026)
    bg=read(ROOT/'data/DKITCHEN_ch08.wav')[1600000:]
    report={}
    for day in [DEV,TEST]:
        rows=list(records([day]))
        stats,pred=metrics(rows,clf)
        (ROOT/'reports'/('audio-'+day+'.json')).write_text(json.dumps(pred,indent=2))
        report[day]=stats
        print(day,stats,flush=True)
    report['stress'],_=metrics([(k,augment(x,bg,rng,loss=12),a) for k,x,a in rows],clf)
    presses=[x[a:b] for _,x,ann in rows for a,b,c in ann if c=='Drug']
    inhales=[x[a:b] for _,x,ann in rows for a,b,c in ann if c=='Inhale']
    checks=Counter()
    for i,x in enumerate(inhales):
        y=rng.normal(0,1e-5,32000)
        p=presses[i%len(presses)]
        t=8000+800*(i%4)
        y[8000:8000+len(x)]+=x
        y[t:t+len(p)]+=p*.5
        result=analyze(y,clf)
        checks['trials']+=1
        checks['both_onsets_within_150ms']+=int(any(abs(r['start_ms']-1000)<=150 and
            r['press_delta_ms'] is not None and abs(r['start_ms']+r['press_delta_ms']-t/8)<=150
            and r['overlap_ms']>0 for r in result['inhales']))
        checks['hiss_candidates']+=sum(e['type']=='hiss_candidate' for e in result['events'])
    report['synthetic']=dict(checks)
    report['kitchen_100s_false_events']=dict(Counter(e['type'] for i in range(10)
        for e in analyze(bg[i*80000:(i+1)*80000],clf)['events']))
    print(report['stress'],checks,report['kitchen_100s_false_events'])
    (ROOT/'reports/audio-only.json').write_text(json.dumps(report,indent=2))
