"""Independent frame classifiers with calibration on two disjoint recording dates."""
import numpy as np
import joblib
from scipy.signal import firwin2, fftconvolve
from scipy.ndimage import gaussian_filter1d
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.linear_model import LogisticRegression
from threadpoolctl import threadpool_limits
from acoustics import ROOT, features, read, records, CLASSES, augment

PATH=ROOT/'models/refined.joblib'
CAL={'2018-02-02','2018-02-08'}

def microphone(x,rng):
    # Illustrative responses only. Symmetric FIR convolution compensates the filter delay.
    db=[-38,rng.uniform(-18,-3),rng.uniform(-5,1),0,rng.uniform(-4,5),
        rng.uniform(-5,5),rng.uniform(-10,2),-24]
    taps=firwin2(129,[0,100,300,700,1550,2500,3600,4000],10**(np.array(db)/20),fs=8000)
    return fftconvolve(x,taps,mode='same')

def extra(z):
    # Local and long-range contrasts reduce reliance on absolute microphone gain.
    base=z[:,:14]
    t=np.arange(len(z))
    mid=gaussian_filter1d(base,8,axis=0)
    context=gaussian_filter1d(base,45,axis=0)
    change=mid[np.minimum(t+12,len(t)-1)]-mid[np.maximum(t-12,0)]
    sd=np.sqrt(np.maximum(gaussian_filter1d(base**2,8,axis=0)-mid**2,0))
    return np.column_stack([z,mid-context,sd,change,mid-np.median(mid,axis=0)])

def scores(bundle,z,raw=False):
    X=extra(z)
    with threadpool_limits(2):
        logits=np.asarray([m.decision_function(X) for m in bundle['models']])
    if raw:return logits
    return np.asarray([m.predict_proba(v[:,None])[:,1] for m,v in zip(bundle['cal'],logits)])

def fit():
    rng=np.random.default_rng(818)
    train=[row for row in records() if row[0][7:17] not in CAL]
    noise=read(ROOT/'data/DKITCHEN_ch08.wav')[:1600000]
    bank={k:[x[a:b] for _,x,ann in train for a,b,c in ann if c==k] for k in CLASSES}
    def take(k):return bank[k][rng.integers(len(bank[k]))]
    xs=[];ys=[]
    def append(x,ann,stride=6):
        z=extra(features(x)[0])
        idx=np.arange(rng.integers(stride),len(z),stride)
        target=np.zeros((len(idx),3),np.uint8)
        for a,b,c in ann:
            if c in CLASSES:target[(idx*80>=a)&(idx*80<b),CLASSES.index(c)]=1
        xs.append(z[idx]);ys.append(target)
    for _,x,ann in train:
        append(x,ann,4)
        append(microphone(augment(x,noise,rng),rng),ann)
    for i in range(640):
        x=rng.normal(0,10**rng.uniform(-5.4,-3.7),36000)
        a=rng.integers(5000,10500); b=a+rng.integers(-3200,5300)
        c='Exhale' if rng.random()<.3 else 'Inhale'
        ann=[]
        for label,start in [(c,a),('Drug',b)]:
            if rng.random()<.18:continue
            clip=take(label)
            x[start:start+len(clip)]+=clip*rng.uniform(.15,1)
            ann.append((start,start+len(clip),label))
        if i%3==0:x=microphone(augment(x,noise,rng),rng)
        append(x,ann)
    X,Y=np.vstack(xs),np.vstack(ys)
    print('training files and frames',len(train),X.shape,Y.sum(0),flush=True)
    bundle={'models':[],'cal':[]}
    with threadpool_limits(4):
        for j in range(3):
            m=HistGradientBoostingClassifier(max_iter=100,max_leaf_nodes=25,l2_regularization=2,
                    early_stopping=False,random_state=42).fit(X,Y[:,j])
            bundle['models'].append(m)
            print(CLASSES[j],flush=True)
    xs.clear();ys.clear()
    for _,x,ann in records(CAL):append(x,ann,2)
    with threadpool_limits(3):
        for j,m in enumerate(bundle['models']):
            s=m.decision_function(np.vstack(xs))
            bundle['cal'].append(LogisticRegression().fit(s[:,None],np.vstack(ys)[:,j]))
    joblib.dump(bundle,PATH,compress=3)
    print(PATH,PATH.stat().st_size)
if __name__=='__main__':fit()
