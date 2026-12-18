"""Reproduce both versions on identical files and deterministic perturbations."""
from collections import Counter
import json
import sys
import numpy as np
from acoustics import DEV, TEST, ROOT, augment, read, records
from audio_only import analyze, load_models
from bench_audio import metrics
from external_test import watch
from refine import microphone
from validate_audio import validate, distractors

def overlaps(rows, model, rng, expanded=False):
    presses = [x[a:b] for _,x,ann in rows for a,b,c in ann if c=='Drug']
    breaths = [x[a:b] for _,x,ann in rows for a,b,c in ann if c=='Inhale']
    counts = Counter()
    for i in range(126 if expanded else len(breaths)):
        x = breaths[i%len(breaths)]
        y = rng.normal(0,1e-5,32000)
        p = presses[i%len(presses)]
        offset = [-250,-100,0,100,250,400][i//21] if expanded else 100*(i%4)
        t = 8000+8*offset
        gain = 10**rng.uniform(-1,0) if expanded else .5
        y[8000:8000+len(x)] += x
        y[t:t+len(p)] += p*gain
        if expanded and i%2: y = microphone(y,rng)
        result = analyze(y,model)
        counts['trials'] += 1
        counts['paired'] += int(any(abs(r['start_ms']-1000)<=150 and
            r['press_delta_ms'] is not None and abs(r['start_ms']+r['press_delta_ms']-t/8)<=150
            and r['overlap_ms']>0 for r in result['inhales']))
        counts['hiss_candidates'] += sum(e['type']=='hiss_candidate' for e in result['events'])
    return counts

def compare(version):
    model = load_models(version=version)
    report = {}
    dest = ROOT/'reports'/('compare-'+version+'.json')
    def save(key,value):
        report[key] = value
        dest.write_text(json.dumps(report,indent=2,allow_nan=False))
        print(key,value,flush=True)
    rows = list(records([DEV,TEST]))
    dest_predictions=ROOT/'reports'/f'predictions-{version}.json' if version in ('v5','v6') else None
    save('clean',validate(rows,model,dest_predictions))
    rows = list(records([TEST]))
    rng = np.random.default_rng(2026)
    bg = read(ROOT/'data/DKITCHEN_ch08.wav')[1600000:]
    save('kitchen',metrics([(k,augment(x,bg,rng,loss=12),a) for k,x,a in rows],model)[0])
    save('original',overlaps(rows,model,rng))
    rng = np.random.default_rng(318)
    save('mic',metrics([(k,microphone(x,rng),a) for k,x,a in rows],model)[0])
    clips = sorted((ROOT/'data/external').glob('*.wav'))
    assert len(clips)==34
    save('controls',dict(original=distractors(model),
        external_triggered=sum(bool(analyze(np.pad(read(f),4000),model)['events']) for f in clips),
        kitchen_markers=sum(len(analyze(bg[i*80000:(i+1)*80000],model)['events']) for i in range(10))))
    save('expanded',overlaps(rows,model,np.random.default_rng(772),True))
    data = list(watch())
    held = [r for r in data if r[0].startswith(('DPI-Watch/s6_','DPI-Watch/s7_'))]
    assert len(held)==21
    for key,subset in [('watch_all',data),('watch_holdout',held)]:
        stats = metrics(subset,model)[0]
        del stats['actuation']
        save(key,stats)
    if version=='v4':
        stats = metrics(held,load_models(version='watch'))[0]
        del stats['actuation']
        save('watch_adapted',stats)

if __name__=='__main__':
    for version in sys.argv[1:] or ['v3','v4']:
        compare(version)
