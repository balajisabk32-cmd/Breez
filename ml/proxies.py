"""Extra engineering checks. No calibrated distance or real spray labels."""
import json
import numpy as np
from scipy.ndimage import uniform_filter1d
from acoustics import TEST, ROOT, features, records
from audio_only import hiss_segments, load_models
from bench_audio import metrics
from refine import microphone

def compress(x,rng):
    x = microphone(x,rng)
    rms = np.sqrt(np.maximum(uniform_filter1d(x*x,1600),0)+1e-10)
    gain = np.clip(.04/rms,.2,20)
    return np.round(2048*np.tanh(x*gain))/2048

def proxy(rng):
    hits = dict(burst=0,click_only=0)
    for i in range(100):
        x = rng.normal(0,1e-5,16000)
        x[4000] += .2
        t = 4000+rng.integers(80,1600)
        length = rng.integers(800,3400)
        if i%2:
            x[t:t+length] += rng.normal(0,.015,length)
        _,db,floor,flat,hi = features(microphone(x,rng))
        intervals = hiss_segments(flat,hi,(db>floor+3)&(db>-80))
        if i%2:
            hits['burst'] += int(any(abs(a*80-t)<=400 and abs(b*80-t-length)<=400 for a,b in intervals))
        else:
            hits['click_only'] += int(bool(intervals))
    return hits

if __name__=='__main__':
    rng = np.random.default_rng(651)
    rows = [(k,compress(x,rng),ann) for k,x,ann in records([TEST])]
    report = dict(standalone_hiss_50_each=proxy(rng))
    for version in ['v3','v4']:
        report[version] = metrics(rows,load_models(version=version))[0]
    print(report)
    (ROOT/'reports/proxies.json').write_text(json.dumps(report,indent=2))
