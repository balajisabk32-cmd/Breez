"""Paired file bootstrap for descriptive uncertainty on the development recordings."""
import json
import numpy as np
from acoustics import ROOT, DEV, TEST, records
from audio_only import load_models
from bench_audio import metrics
from calibrate_events import examples
from jsonschema import Draft202012Validator

def counts(rows,predictions):
    counts = []
    for row in rows:
        samples = examples([row],predictions)
        hits = sum(hit for group in samples.values() for _,_,hit in group)
        predicted = sum(map(len,samples.values()))
        refs = sum(1 if c=='Drug' else 2 for _,_,c in row[2] if c in ('Drug','Inhale','Exhale'))
        counts.append((hits,predicted,refs))
    return np.array(counts)

def f1(x):
    return 2*x[...,0]/(x[...,1]+x[...,2])

if __name__=='__main__':
    folder = ROOT/'reports'
    rows = list(records([DEV,TEST]))
    before = {}
    for date in (DEV,TEST):
        before.update(json.loads((folder/f'audio-{date}.json').read_text()))
    validator = Draft202012Validator(json.loads((ROOT/'audio.schema.json').read_text()))
    stats,after = metrics(rows,load_models(version='v4'))
    for output in after.values():validator.validate(output)
    a,b = counts(rows,before),counts(rows,after)
    assert len(a)==len(b)==50
    idx = np.random.default_rng(925).integers(0,len(rows),(10000,len(rows)))
    delta = f1(b[idx].sum(axis=1))-f1(a[idx].sum(axis=1))
    report = dict(before=a.sum(0).tolist(),after=b.sum(0).tolist(),
                  delta_points=100*(f1(b.sum(0))-f1(a.sum(0))),
                  interval_points=np.percentile(100*delta,[2.5,97.5]).tolist())
    print(report)
    (folder/'bootstrap.json').write_text(json.dumps(report,indent=2))
    (folder/'predictions-v4.json').write_text(json.dumps(after,indent=2))
