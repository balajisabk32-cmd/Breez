"""Compare final event predictions, keeping speech controls and simulations separate."""
import json
import csv
from collections import defaultdict
import numpy as np
from pathlib import Path

folder = Path(__file__).resolve().parent/'reports'

def paired(results):
    predictions = [json.loads((folder/f'predictions-{v}.json').read_text()) for v in ['v4','v5']]
    assert predictions[0].keys()==predictions[1].keys()
    refs = defaultdict(lambda:defaultdict(list))
    with (folder.parent/'data/rda/events_ms.csv').open() as source:
        for r in csv.DictReader(source):
            k = r['class'].lower()
            if k=='drug':refs[r['file']]['actuation'].append(float(r['start_ms']))
            elif k in ('inhale','exhale'):
                for edge in ['start','end']:
                    refs[r['file']][k+'_'+edge].append(float(r[edge+'_ms']))
    lines=['','| Tolerance | V4 F1 | V5 F1 |','|---|---:|---:|']
    for tol in (100,150,200):
        totals=[]
        for data,report in zip(predictions,results):
            counts=[]
            for name in sorted(data):
                h,p,n=0,0,0
                for kind in report['clean']['events']:
                    targets=sorted(refs[name][kind])
                    n+=len(targets)
                    for e in data[name]['events']:
                        if e['type']!=kind:continue
                        p+=1
                        t=e['t_ms']
                        while targets and targets[0]<t-tol:targets.pop(0)
                        if targets and targets[0]<=t+tol:
                            targets.pop(0)
                            h+=1
                counts.append((2*h,p+n))
            totals.append(np.array(counts))
        rates=[np.divide(*x.sum(axis=0)) for x in totals]
        lines.append(f'| {tol} ms | {rates[0]:.1%} | {rates[1]:.1%} |')
        if tol==150:
            assert np.allclose(rates,[pooled(r['clean']['events']) for r in results])
            idx=np.random.default_rng(510).integers(0,len(counts),(10000,len(counts)))
            a,b=[np.divide(*x[idx].sum(axis=1).T) for x in totals]
            low,high=np.percentile(100*(b-a),[2.5,97.5])
    lines.extend(['',f'At 150 ms, 10,000 paired file resamples gave a descriptive 95% interval of {low:+.1f} to {high:+.1f} F1 points for the change. This ignores repeated speakers and model selection on these recordings.'])
    return lines

def pooled(events):
    h,p,n = [sum(e[k] for e in events.values()) for k in ('matches','predicted','references')]
    return 2*h/(p+n)

def row(name,values,goal=None):
    cells = [name,*[f'{100*v:.1f}%' for v in values]]
    cells.append('—' if goal is None else f'{goal}%')
    cells.append('—' if goal is None else ('Met' if values[1]*100>=goal else 'Missed'))
    return '| '+' | '.join(cells)+' |'

def main():
    results = [json.loads((folder/f'compare-{v}.json').read_text()) for v in ['v4','v5']]
    assert all(len(r['watch_holdout'])==4 for r in results)
    lines = ['# V5 experimental comparison','',
        'V4 remains the default. Both versions use the same 50 RDA development recordings. Predictions match one-to-one within 150 ms. Repeated inspection and tuning limit the conclusions.','',
        '| Metric | V4 | V5 | Target | V5 result |','|---|---:|---:|---:|---|']
    for key,goal in [('actuation',100),('inhale_start',95),('inhale_end',None),('exhale_start',None),('exhale_end',85)]:
        for metric in ['recall','precision']:
            lines.append(row(key.replace('_',' ')+' '+metric,
                         [r['clean']['events'][key][metric] for r in results],goal if metric=='recall' else None))
    for key in ['original','expanded']:
        lines.append(row(key+' overlap',[r[key]['paired']/r[key]['trials'] for r in results],
                         85 if key=='expanded' else None))
    lines.append(row('Overall event micro F1',[pooled(r['clean']['events']) for r in results],90))
    for k in ['kitchen','mic']:
        lines.append(row('Simulated '+k+' micro F1',[pooled(r[k]) for r in results]))
    lines.extend(['','| Counts | V4 | V5 |','|---|---:|---:|'])
    for key in ['original','expanded']:
        lines.append('| '+key+' overlap | '+' | '.join(f"{r[key]['paired']}/{r[key]['trials']}" for r in results)+' |')
    for key in ['duration','coordination']:
        lines.append('| '+key+' within 150 ms | '+' | '.join(f"{r['clean'][key]['within_150']}/{r['clean'][key]['eligible']}" for r in results)+' |')
    controls = [r['controls'] for r in results]
    triggers = [c['external_triggered']+sum(g['clips_triggering'] for g in c['original'].values()) for c in controls]
    lines.append(f'| Negative clips triggering | {triggers[0]}/79 | {triggers[1]}/79 |')
    lines.append('| Kitchen-only markers in 100 s | '+' | '.join(str(c['kitchen_markers']) for c in controls)+' |')
    lines.extend(['','The 126 mixtures reuse shorter February 6 clips with varied gain, microphone filtering and six delays. Both onsets must match and be paired with positive overlap. These are correlated synthetic trials. The 21-trial check uses the original narrower delay range.','',
        'V5 reports frame scores. They have no separate timing calibration. The frame Brier section in the raw files covers only the common tree classifiers.','',
        'Real phone performance and synchronized video accuracy remain unknown. See [methods](../V5.md), [V4 counts](compare-v4.json) and [V5 counts](compare-v5.json).'])
    lines.extend(paired(results))
    (folder/'v5.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')

if __name__=='__main__':main()
