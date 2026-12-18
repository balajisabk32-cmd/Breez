"""Mine high-scoring nuisance windows using the frozen v4 temporal model."""
import numpy as np
import joblib
from sklearn.ensemble import ExtraTreesClassifier
from scipy.ndimage import uniform_filter1d
from acoustics import ROOT, records, features, read, CLASSES
from refine import CAL
from interference import describe
from temporal import infer, load_net

def nuisances():
    rng = np.random.default_rng(861)
    for path in sorted((ROOT/'data/negative_train').glob('*.wav')):
        yield read(path)
    for i in range(10):
        x = read(ROOT/f'data/v5-negative/{i}_george_2.wav')
        yield np.tile(np.pad(x,(400,1000)),4)
    t = np.arange(32000)/8000
    for i in range(40):
        f = rng.uniform(42,180)
        x = .005*uniform_filter1d(rng.normal(size=len(t)),rng.integers(2,25))
        x += .002*np.sin(2*np.pi*f*t)*np.sin(2*np.pi*.7*t)
        if i%2:
            for j in rng.integers(0,30500,7):
                x[j:j+1000] += .03*rng.normal(size=1000)*np.exp(-t[:1000]*rng.uniform(35,220))
        yield x

def fit():
    X,Y = [],[]
    for name,x,labels in records():
        if name[7:17] in CAL:continue
        z = features(x)[0]
        for a,b,c in labels:
            if c in CLASSES and b-a>1200:
                X.append(describe(z[a//80:b//80]))
                Y.append(1)
    net = load_net()
    for x in nuisances():
        scores = infer(x,net)
        z = features(x)[0]
        for channel in scores:
            for w in [40,100,160]:
                if w>=len(z):continue
                start = np.convolve(channel,np.ones(w),'valid').argmax()
                X.append(describe(z[start:start+w]))
                Y.append(0)
    print('windows, positives',len(Y),sum(Y))
    dest = ROOT/'models/v5'
    dest.mkdir(exist_ok=True)
    clf = ExtraTreesClassifier(n_estimators=100,min_samples_leaf=2,random_state=861,class_weight='balanced')
    joblib.dump(clf.fit(X,Y),dest/'reject.joblib',compress=3)

if __name__=='__main__':
    import subprocess
    folder=ROOT/'data/v5-negative'
    folder.mkdir(exist_ok=True)
    for i in range(10):
        path=folder/f'{i}_george_2.wav'
        if not path.exists():
            url='https://raw.githubusercontent.com/Jakobovski/free-spoken-digit-dataset/master/recordings/'+path.name
            tmp=path.with_suffix('.part')
            subprocess.run(['curl','-fsSL','--retry','2','--max-time','30',url,'-o',str(tmp)],check=True)
            read(tmp)
            tmp.replace(path)
    fit()
