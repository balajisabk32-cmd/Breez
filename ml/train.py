"""Train a 0.5 s RDA event classifier. Run python ml/train.py."""
from pathlib import Path
import csv, hashlib, io, wave, zipfile
import numpy as np
from scipy.fft import dct, rfft
from sklearn.ensemble import ExtraTreesClassifier
from sklearn.metrics import confusion_matrix, precision_recall_fscore_support
from sklearn.model_selection import LeaveOneGroupOut
import joblib

ROOT = Path(__file__).resolve().parent
DATA = ROOT/'data'
REPORT = ROOT/'reports'
MODELS = ROOT/'models'
CLASSES = ['Drug','Inhale','Exhale','Noise']
freq = np.arange(129)*8000/256
edges = 700*(np.geomspace(1,1+4000/700,28)-1)
mel = np.maximum(0, np.minimum(
    (freq-edges[:-2,None])/(edges[1:-1]-edges[:-2])[:,None],
    (edges[2:,None]-freq)/(edges[2:]-edges[1:-1])[:,None]))

def features(pcm, temporal=False):
    """Input is 4000 mono PCM16 samples at 8 kHz."""
    x = np.asarray(pcm,dtype=float)/32768
    if x.shape != (4000,):
        raise ValueError('expected exactly 4000 samples')
    x -= x.mean()
    frames = np.lib.stride_tricks.sliding_window_view(x,200)[::80]
    power = abs(rfft(frames*np.hanning(200),256))**2
    norm = power/(power.sum(1,keepdims=True)+1e-12)
    coeff = dct(np.log(1e-10+power@mel.T),type=2,norm='ortho')[:,:13]
    flux = np.linalg.norm(np.diff(np.sqrt(norm),axis=0,prepend=np.sqrt(norm[:1])),axis=1)
    zcr = (np.diff(np.signbit(frames),axis=1)).mean(1)
    frame_features = np.column_stack([coeff,norm@freq,flux,zcr,
        np.log(1e-10+np.mean(frames**2,axis=1))])
    base = np.concatenate([frame_features.mean(0),frame_features.std(0),
        np.abs(np.diff(frame_features,axis=0)).mean(0),
        np.percentile(frame_features,[10,90],axis=0).ravel()])
    if temporal:
        # Preserve the order of attack and decay within a sliding audio window.
        return np.concatenate([base,frame_features.reshape(6,8,17).mean(1).ravel()])
    return base

def write(path,header,rows):
    with path.open('w',newline='',encoding='utf8') as f:
        w=csv.writer(f)
        w.writerow(header)
        w.writerows(rows)

def prepare():
    with (DATA/'rda/events_ms.csv').open() as f:
        rows=list(csv.DictReader(f))
    X,y,meta=[],[],[]
    seen={}
    conflicts=set()
    with zipfile.ZipFile(DATA/'rda-benchmark.zip') as z:
        lookup={'/'.join(n.split('/')[-2:]):n for n in z.namelist() if n.endswith('.wav')}
        current=None
        for row in rows:
            file=row['file']
            if file!=current:
                with wave.open(io.BytesIO(z.read(lookup[file]))) as w:
                    assert (w.getframerate(),w.getsampwidth(),w.getnchannels())==(8000,2,1)
                    audio=np.frombuffer(w.readframes(w.getnframes()),dtype='<i2')
                current=file
            a,b=int(row['start_sample']),int(row['end_sample'])
            assert 0<=a<b<=len(audio)
            start=max(0,min((a+b)//2-2000,len(audio)-4000))
            clip=audio[start:start+4000]
            key=hashlib.sha256(clip.tobytes()).digest()
            if key in seen:
                if y[seen[key]]!=row['class']:
                    conflicts.add(seen[key])
                continue
            seen[key]=len(y)
            X.append(features(clip))
            y.append(row['class'])
            meta.append((file,a,b,start,Path(file).name[3:13],file.split('/')[0]))
    keep=[i for i in range(len(y)) if i not in conflicts]
    meta=[meta[i] for i in keep]
    X,y=np.asarray(X)[keep],np.asarray(y)[keep]
    assert np.isfinite(X).all()
    np.savez_compressed(DATA/'rda_features.npz',X=X,y=y,metadata=np.array(meta))
    print('Unique windows, features:',X.shape,flush=True)
    return X,y,meta

def model():
    return ExtraTreesClassifier(n_estimators=160,min_samples_leaf=2,
        max_depth=18,class_weight='balanced',random_state=42,n_jobs=4)

def evaluate(X,y,meta):
    metrics=[]
    predictions=[]
    for split,col in [('date',4),('folder',5)]:
        groups=np.array([m[col] for m in meta])
        pred=np.full_like(y,'')
        for tr,te in LeaveOneGroupOut().split(X,y,groups):
            assert set(y[tr])==set(CLASSES)
            pred[te]=model().fit(X[tr],y[tr]).predict(X[te])
        assert all(pred!='')
        predictions.append(pred)
        cm=confusion_matrix(y,pred,labels=CLASSES)
        write(REPORT/f'confusion_{split}.csv',['actual/predicted',*CLASSES],
              [[c,*r] for c,r in zip(CLASSES,cm)])
        p,r,f,n=precision_recall_fscore_support(y,pred,labels=CLASSES,zero_division=0)
        print(split,'accuracy',np.mean(y==pred),'macro F1',f.mean(),cm,sep='\n',flush=True)
        for i,c in enumerate(CLASSES):
            metrics.append([split,c,n[i],cm[i,i],p[i],r[i],f[i]])
        metrics.append([split,'overall',len(y),cm.trace(),'',np.mean(y==pred),''])
    write(REPORT/'metrics.csv',['held_out','class','n','correct','precision','recall_or_accuracy','f1'],metrics)
    write(REPORT/'predictions.csv',['file','start','end','window_start','date','folder','actual','pred_date','pred_folder'],
          [[*m,t,d,g] for m,t,d,g in zip(meta,y,*predictions)])

if __name__=='__main__':
    for p in [REPORT,MODELS]:
        p.mkdir(exist_ok=True)
    X,y,meta=prepare()
    evaluate(X,y,meta)
    final=model().fit(X,y)
    dest=MODELS/'event_gate.joblib'
    joblib.dump(final,dest,compress=3)
    assert np.array_equal(joblib.load(dest).predict(X),final.predict(X))
    print('Verified model reload',dest)
