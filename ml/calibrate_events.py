"""Regularized event reliability fitted on calibration dates only."""
import json
from collections import defaultdict
import numpy as np
from scipy.optimize import minimize
from acoustics import records,ROOT
from refine import CAL
from audio_only import load_models
from bench_audio import metrics

def examples(rows,results):
    pairs=defaultdict(list)
    for name,_,ann in rows:
        refs=defaultdict(list)
        for a,b,c in sorted(ann):
            if c=='Drug': refs['actuation'].append(a/8)
            else:
                refs[c.lower()+'_start'].append(a/8)
                refs[c.lower()+'_end'].append(b/8)
        for event in results[name]['events']:
            if 'conf' not in event:continue
            key=event['type']
            times=refs[key]
            t=event['t_ms']
            while times and times[0]<t-150:times.pop(0)
            hit=int(bool(times) and times[0]<=t+150)
            if hit:times.pop(0)
            pairs[key].append((event['frame_score'],event['conf'],hit))
    return pairs

def evaluate(rows,results):
    report={}
    for key,samples in examples(rows,results).items():
        raw,adjusted,y=np.array(samples).T
        report[key]=dict(n=len(y),frame=float(np.mean((raw-y)**2)),event=float(np.mean((adjusted-y)**2)))
    return report

if __name__=='__main__':
    import argparse
    parser=argparse.ArgumentParser()
    parser.add_argument('--version',choices=['v4','v6'],default='v4')
    version=parser.parse_args().version
    rows=list(records(CAL))
    _,results=metrics(rows,load_models(False,version))
    table={}
    for key,samples in examples(rows,results).items():
        p,_,y=np.array(samples).T
        p=np.clip(p,.0001,.9999)
        def loss(params):
            a,b=params
            l=a+b*np.log(p/(1-p))
            return np.sum(np.logaddexp(0,l)-y*l)+2*(a*a+(b-1)**2)
        fit=minimize(loss,[0,1],bounds=[(-4,4),(0,3)])
        assert fit.success
        table[key]=fit.x.tolist()
    assert len(table)==5
    table['actuation']=[0,1]
    if version=='v6':
        # Development comparison supported a correction only for exhale ends.
        for key in table:
            if key!='exhale_end':table[key]=[0,1]
    print(table)
    folder=ROOT/'models'/version
    folder.mkdir(exist_ok=True)
    (folder/'timing.json').write_text(json.dumps(table,indent=2))
