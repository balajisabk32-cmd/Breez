"""Evaluate offline timing, calibration, interference and response perturbations."""
import numpy as np
import json
from collections import Counter
from acoustics import ROOT,DEV,TEST,CLASSES,features,records,read
from refine import microphone,scores
from bench_audio import metrics
from audio_only import analyze,load_models
from calibrate_events import evaluate

def errors(values,total):
    return dict(eligible=total,matched=len(values),within_150=sum(abs(v)<=150 for v in values),
                median_absolute_ms=float(np.median(np.abs(values))) if values else None,
                p90_absolute_ms=float(np.percentile(np.abs(values),90)) if values else None)

def validate(rows,model,save_predictions=None):
    event_stats,results=metrics(rows,model)
    if save_predictions is not None:
        save_predictions.write_text(json.dumps(results,indent=2,allow_nan=False))
    duration=[];coord=[];nd=nc=0;raw=[];cal=[];targets=[]
    for file,x,ann in rows:
        z=features(x)[0]
        raw.append(1/(1+np.exp(-scores(model,z,True))))
        cal.append(scores(model,z))
        target=np.zeros((3,len(z)))
        for a,b,c in ann:
            if c in CLASSES:target[CLASSES.index(c),(a+79)//80:(b+79)//80]=1
        targets.append(target)
        pred=list(results[file]['inhales'])
        breaths=[(a/8,b/8) for a,b,c in ann if c=='Inhale']
        presses=[a/8 for a,b,c in ann if c=='Drug']
        for a,b in sorted(breaths):
            nd+=1
            near=[p for p in presses if a-2000<=p<=min(b+600,a+3000)]
            possible=len(near)==1 and sum(u-2000<=near[0]<=min(v+600,u+3000) for u,v in breaths)==1
            nc+=int(possible)
            if not pred:continue
            r=min(pred,key=lambda row:abs(row['start_ms']-a))
            if abs(r['start_ms']-a)>500 or r['duration_ms'] is None:continue
            pred.remove(r)
            duration.append(r['duration_ms']-(b-a))
            if possible and r['press_delta_ms'] is not None:
                coord.append(r['press_delta_ms']-(near[0]-a))
    y=np.hstack(targets)
    return dict(events=event_stats,event_brier=evaluate(rows,results),duration=errors(duration,nd),coordination=errors(coord,nc),
                brier={name:dict(zip(CLASSES,((np.hstack(s)-y)**2).mean(axis=1)))
                       for name,s in [('raw',raw),('calibrated',cal)]})

def distractors(model):
    base=ROOT/'data/distractors'
    clips=sorted(base.glob('*.wav'))
    if len(clips)!=35:raise ValueError('Expected 35 held-out distractors')
    rng=np.random.default_rng(111)
    test=[(f.name.split('-')[0],np.pad(read(f),(4000,4000))) for f in clips]
    for i in range(10):
        x=rng.normal(0,.0001,32000)
        for k in [6000,13000,16700]:
            t=np.arange(1200)/8000
            x[k:k+1200]+=.25*np.sin(2*np.pi*rng.uniform(250,2200)*t)*np.exp(-t*100)
        test.append(('synthetic_tap',x))
    counts={}
    for c,x in test:
        events=analyze(x,model)['events']
        group=counts.setdefault(c,Counter())
        group['clips']+=1
        group['clips_triggering']+=int(bool(events))
        group.update(e['type'] for e in events if not e['type'].endswith('_end'))
    return counts

if __name__=='__main__':
    model=load_models()
    report={}
    for date in [DEV,TEST]:
        rows=list(records([date]))
        report[date]=validate(rows,model)
        print(date,report[date],flush=True)
    rng=np.random.default_rng(318)
    report['mic_response']=metrics([(f,microphone(x,rng),a) for f,x,a in rows],model)[0]
    report['interference']=distractors(model)
    print(report['interference'],flush=True)
    (ROOT/'reports/validation.json').write_text(json.dumps(report,indent=2))
