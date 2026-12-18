"""Demo-only exhale veto trained with ESC-50 folds 2-4."""
import joblib
import numpy as np
from sklearn.ensemble import ExtraTreesClassifier
from acoustics import ROOT,features,records,read
from refine import CAL

GATE=ROOT/'models/exhale_gate.joblib'

def describe(z):
    # Relative spectral distribution and envelope dynamics, independent of overall gain.
    x=z[:,:14].copy()
    x[:,9]-=x[:,9].max()
    x=np.delete(x,10,axis=1)
    return np.r_[np.percentile(x,[5,25,50,75,95],axis=0).flatten(),x.std(0),np.abs(np.diff(x,axis=0)).mean(0)]

def fit():
    X=[];y=[]
    for name,x,ann in records():
        if name[7:17] in CAL:continue
        z=features(x)[0]
        for a,b,c in ann:
            if c=='Exhale' and b-a>1200:
                X.append(describe(z[a//80:b//80]));y.append(1)
    clips=sorted((ROOT/'data/negative_train').glob('*.wav'))
    assert len(clips)==48
    for f in clips:
        z=features(read(f))[0]
        for width in (50,100,150,200):
            for a in range(0,len(z)-width+1,30):
                w=z[a:a+width]
                if w[:,9].max()>z[:,9].max()-20:
                    X.append(describe(w));y.append(0)
    print(len(X),sum(y))
    model=ExtraTreesClassifier(n_estimators=96,min_samples_leaf=2,class_weight='balanced',random_state=12)
    joblib.dump(model.fit(X,y),GATE,compress=3)

if __name__=='__main__':fit()
