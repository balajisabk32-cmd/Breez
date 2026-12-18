"""Learn transition evidence independently from the sound-state classifiers."""
import numpy as np
import joblib
from scipy.ndimage import gaussian_filter1d
from sklearn.ensemble import HistGradientBoostingClassifier
from threadpoolctl import threadpool_limits
from acoustics import ROOT,read,records,features,augment
from refine import CAL,microphone

MODEL=ROOT/'models/edges.joblib'

def descriptors(z):
    x=z[:,:14]
    t=np.arange(len(x))
    parts=[x]
    for width in (2,7,18):
        smooth=gaussian_filter1d(x,width/2,axis=0)
        pre=smooth[np.maximum(t-width,0)]
        post=smooth[np.minimum(t+width,len(x)-1)]
        parts.extend([pre,post,post-pre])
    return np.column_stack(parts)

def fit():
    rows=[r for r in records() if r[0][7:17] not in CAL]
    rng=np.random.default_rng(198)
    noise=read(ROOT/'data/DKITCHEN_ch08.wav')[:1600000]
    pieces={k:[x[a:b] for _,x,ann in rows for a,b,c in ann if c==k] for k in ['Drug','Inhale','Exhale']}
    X=[];Y=[]
    def collect(x,ann):
        d=descriptors(features(x)[0])
        y=np.zeros((len(d),3),np.uint8)
        take=np.zeros(len(d),bool)
        take[rng.integers(10)::10]=True
        for a,b,c in ann:
            if c not in ('Drug','Exhale'):continue
            for pos,k in ([(a,0)] if c=='Drug' else [(a,1),(b,2)]):
                i=round(pos/80)
                y[max(i-4,0):i+5,k]=1
                take[max(i-12,0):i+13:2]=True
        X.append(d[take]);Y.append(y[take])
    for _,x,ann in rows:
        collect(x,ann)
        collect(microphone(augment(x,noise,rng),rng),ann)
    for i in range(850):
        x=rng.normal(0,10**rng.uniform(-5.6,-4),30000)
        a=rng.integers(4400,8500)
        ann=[]
        for name,t in [('Inhale' if i%4 else 'Exhale',a),('Drug',a+rng.integers(-3300,6500))]:
            if rng.random()<.14:continue
            bank=pieces[name]
            clip=bank[rng.integers(len(bank))][:len(x)-t]
            x[t:t+len(clip)]+=clip*rng.uniform(.2,1)
            ann.append((t,t+len(clip),name))
        if i%3==0:x=microphone(augment(x,noise,rng),rng)
        collect(x,ann)
    X=np.vstack(X);Y=np.vstack(Y)
    print(X.shape,Y.sum(0),flush=True)
    with threadpool_limits(4):
        models=[HistGradientBoostingClassifier(max_iter=70,max_leaf_nodes=18,l2_regularization=1,
            early_stopping=False,random_state=2).fit(X,Y[:,k]) for k in range(3)]
    joblib.dump(models,MODEL,compress=3)
    print(MODEL.stat().st_size)
if __name__=='__main__':fit()
