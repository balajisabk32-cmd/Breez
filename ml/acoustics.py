"""Audio-only frame features and RDA training. All times use input sample zero."""
from pathlib import Path
from collections import defaultdict
import csv, io, zipfile
import numpy as np
import joblib
from scipy.io import wavfile
from scipy.signal import resample_poly, fftconvolve
from scipy.ndimage import percentile_filter, gaussian_filter1d
from sklearn.ensemble import ExtraTreesClassifier

ROOT=Path(__file__).resolve().parent
MODEL=ROOT/'models/acoustic.joblib'
CLASSES=('Drug','Inhale','Exhale')
DEV='2018-02-05'
TEST='2018-02-06'
HOP=80

def read(source):
    sr,x=wavfile.read(source)
    if sr<8000 or not x.size: raise ValueError('Need nonempty audio at 8 kHz or higher')
    if x.dtype==np.uint8: x=(x.astype(float)-128)/128
    elif x.dtype.kind=='i': x=x.astype(float)/(2**(8*x.itemsize-1))
    elif x.dtype.kind!='f': raise ValueError('Unsupported encoding')
    if x.ndim==2: x=x.mean(axis=1)
    if not np.isfinite(x).all(): raise ValueError('Non-finite input')
    return resample_poly(x,8000,sr) if sr!=8000 else x

def records(dates=None):
    ann=defaultdict(list)
    with (ROOT/'data/rda/events_ms.csv').open() as f:
        for r in csv.DictReader(f):
            day=r['file'][7:17]
            selected = day not in (DEV,TEST) if dates is None else day in dates
            if selected:
                ann[r['file']].append((int(r['start_sample']),int(r['end_sample']),r['class']))
    with zipfile.ZipFile(ROOT/'data/rda-benchmark.zip') as z:
        names={'/'.join(n.split('/')[-2:]):n for n in z.namelist() if n.endswith('.wav')}
        for file,intervals in ann.items():
            yield file,read(io.BytesIO(z.read(names[file]))),intervals

def features(x):
    # Centre 25 ms frames on a 10 ms grid. Use only the band supported by RDA.
    frames=np.lib.stride_tricks.sliding_window_view(np.pad(x,(100,99)),200)[::HOP]
    frames=frames-frames.mean(1,keepdims=True)
    db=10*np.log10(1e-12+np.mean(frames**2,axis=1))
    floor=percentile_filter(db,15,size=501,mode='reflect')
    floor=np.minimum(floor,np.percentile(db,20)+8)
    p=abs(np.fft.rfft(frames*np.hanning(200),256))**2
    bands=10*np.log10(1e-12+np.add.reduceat(p,[1,5,10,17,26,38,54,74,98],axis=1))
    rel=bands-bands.max(1,keepdims=True)
    flat=np.exp(np.log(p[:,4:]+1e-12).mean(1))/(p[:,4:].mean(1)+1e-12)
    hi=p[:,55:].sum(1)/(1e-12+p.sum(1))
    delta=np.diff(db,prepend=db[0])
    base=np.column_stack((rel,db,db-floor,flat,hi,delta))
    t=np.arange(len(db))
    smooth=gaussian_filter1d(base,5,axis=0)
    cols=[base,smooth,gaussian_filter1d(base,18,axis=0)]
    for shift in (-25,-9,9,25):
        cols.append(smooth[np.clip(t+shift,0,len(t)-1)])
    return np.column_stack(cols).astype('f'),db,floor,flat,hi

def augment(x,background,rng,loss=None):
    # Acoustic stress simulation. Gain loss has no measured distance mapping.
    gain=10**(-(rng.uniform(3,18) if loss is None else loss)/20)
    h=np.zeros(800);h[0]=1
    h[rng.integers(50,799,10)]=rng.uniform(-.18,.18,10)
    y=fftconvolve(x,h)[:len(x)]*gain
    bg=np.roll(background,rng.integers(len(background)))[:len(x)]
    rms=lambda s:np.sqrt(np.mean(s*s)+1e-12)
    return y+bg*rms(y)/rms(bg)*10**(-rng.uniform(6,22)/20)

def fit(clean_support=False):
    rng=np.random.default_rng(42)
    rows=list(records())
    if clean_support:
        from refine import CAL
        rows=[r for r in rows if r[0][7:17] not in CAL]
    noise=read(ROOT/'data/DKITCHEN_ch08.wav')[:1600000]
    presses=[x[a:b] for _,x,ann in rows for a,b,c in ann if c=='Drug']
    X=[];Y=[]; mixed=0
    for file,x,ann in rows:
        for synthetic in (False,True):
            intervals=ann.copy()
            y=x.copy()
            if synthetic:
                breaths=[(a,b) for a,b,c in ann if c=='Inhale']
                if breaths and rng.random()<.65:
                    a,b=breaths[0]
                    p=presses[rng.integers(len(presses))]
                    start=max(0,a+int(rng.uniform(-.2,.35)*8000))
                    stop=min(start+len(p),len(y))
                    y[start:stop]+=p[:stop-start]*rng.uniform(.2,1.)
                    intervals.append((start,stop,'Drug')); mixed+=1
                y=augment(y,noise,rng)
            z=features(y)[0]
            idx=np.arange(rng.integers(6),len(z),6)
            targets=np.zeros((len(idx),3),dtype=np.uint8)
            for a,b,c in intervals:
                if c in CLASSES:
                    targets[(idx*80>=a)&(idx*80<b),CLASSES.index(c)]=1
            X.append(z[idx]);Y.append(targets)
    def train():
        Xall=np.vstack(X); yall=np.vstack(Y)
        clf=ExtraTreesClassifier(n_estimators=64,min_samples_leaf=10,max_depth=18,n_jobs=4,random_state=42)
        return clf.fit(Xall,yall)
    MODEL.parent.mkdir(exist_ok=True)
    dest=MODEL.parent/'v4' if clean_support else MODEL.parent
    dest.mkdir(exist_ok=True)
    joblib.dump(train(),dest/'primary.joblib',compress=3)
    if clean_support:return
    # Train on isolated and overlapping sounds with random offsets, including
    # breath-only and press-only controls. Never draw components from evaluation dates.
    breaths=[(x[a:b],c) for _,x,ann in rows for a,b,c in ann if c in ('Inhale','Exhale')]
    for trial in range(480):
        y=rng.normal(0,10**rng.uniform(-5.5,-3.8),36000)
        clip,c=breaths[rng.integers(len(breaths))]
        a=rng.integers(5000,11000)
        p=presses[rng.integers(len(presses))]
        b=a+rng.integers(-3000,4500)
        idx=np.arange(rng.integers(6),len(y)//80,6)
        targets=np.zeros((len(idx),3),dtype=np.uint8)
        if trial%5!=0:
            y[a:a+len(clip)]+=clip*rng.uniform(.35,1.)
            targets[(idx*80>=a)&(idx*80<a+len(clip)),CLASSES.index(c)]=1
        if trial%5!=1:
            y[b:b+len(p)]+=p*rng.uniform(.12,.9)
            targets[(idx*80>=b)&(idx*80<b+len(p)),0]=1
        X.append(features(y)[0][idx]);Y.append(targets)
    joblib.dump(train(),MODEL,compress=3)
    print(MODEL,MODEL.stat().st_size)

if __name__=='__main__':
    import sys
    fit('--clean-support' in sys.argv)
