"""Independent transfer and negative controls. No fitting or threshold selection."""
from collections import defaultdict,Counter
import csv,hashlib,io,json,zipfile
import numpy as np
from scipy.io import wavfile
from acoustics import ROOT,read,features
from audio_only import analyze,load_models,hiss_segments
from bench_audio import metrics

def watch():
    path=ROOT/'data/DPI-Watch.zip'
    with path.open('rb') as f:
        assert hashlib.file_digest(f,'md5').hexdigest()=='f65fd70d784f475fd4882f00ed0274fe'
    labels=defaultdict(list)
    with zipfile.ZipFile(path) as z:
        for row in csv.DictReader(io.StringIO(z.read('DPI-Watch/metadata.csv').decode('utf-8-sig'))):
            label={'exhalation':'Exhale','inhalation':'Inhale','activation':None}[row['label']]
            if label:
                labels[row['filename']].append((int(row['start_index']),int(row['end_index']),label))
        for name in z.namelist():
            if not name.endswith('.wav'):continue
            raw=z.read(name)
            sr,samples=wavfile.read(io.BytesIO(raw))
            ann=labels[name.split('/')[-1]]
            assert all(0<=a<b<=len(samples) for a,b,c in ann)
            yield name,read(io.BytesIO(raw)),[(round(a*8000/sr),round(b*8000/sr),c) for a,b,c in ann]

def controls():
    rng=np.random.default_rng(18)
    counts=Counter()
    for i in range(30):
        for label,burst in [('noise',rng.normal(size=1600)),('tone',np.sin(2*np.pi*rng.uniform(200,3500)*np.arange(1600)/8000)),('click',np.eye(1,1600,800)[0])]:
            x=rng.normal(0,1e-5,8000)
            x[3000:4600]+=.1*burst
            _,db,floor,flat,hi=features(x)
            counts[label]+=int(bool(hiss_segments(flat,hi,(db>floor+3)&(db>-80))))
    return counts

if __name__=='__main__':
    model=load_models()
    clips=sorted((ROOT/'data/external').glob('*.wav'))
    assert len(clips)==34
    groups=defaultdict(Counter)
    for f in clips:
        events=analyze(np.pad(read(f),4000),model)['events']
        c=groups[f.name.split('-')[0]]
        c['clips']+=1
        c['triggered']+=int(bool(events))
        c.update(e['type'] for e in events if not e['type'].endswith('_end'))
    print(groups,flush=True)
    stats,results=metrics(watch(),model)
    assert len(results)==71
    del stats['actuation']
    report=dict(watch_files=len(results),watch_breathing=stats,external=groups,hiss_controls_per_30=controls())
    print(report)
    (ROOT/'reports/external.json').write_text(json.dumps(report,indent=2))
