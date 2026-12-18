"""Train on full RDA timelines. Keep Feb 5 for development and Feb 6 for a final test."""
import csv,io,zipfile
from collections import defaultdict,Counter
import numpy as np
from scipy.io import wavfile
from sklearn.ensemble import ExtraTreesClassifier
from train import ROOT,features
from export_android import export, ASSETS
import joblib

if __name__=='__main__':
    annotations=defaultdict(list)
    with (ROOT/'data/rda/events_ms.csv').open() as f:
        for row in csv.DictReader(f):
            if row['file'][7:17] not in ('2018-02-05','2018-02-06'):
                annotations[row['file']].append((int(row['start_sample']),int(row['end_sample']),row['class']))
    xs=[];ys=[]
    with zipfile.ZipFile(ROOT/'data/rda-benchmark.zip') as z:
        names={'/'.join(n.split('/')[-2:]):n for n in z.namelist() if n.endswith('.wav')}
        for file,intervals in annotations.items():
            sr,x=wavfile.read(io.BytesIO(z.read(names[file])))
            assert sr==8000 and x.dtype==np.int16 and x.ndim==1
            for start in range(0,len(x)-3999,800):
                labels={k for a,b,k in intervals if a<=start+2000<b}
                if len(labels)>1:continue
                ys.append(next(iter(labels),'Noise'))
                xs.append(features(x[start:start+4000],temporal=True))
    print(len(annotations),Counter(ys),flush=True)
    clf=ExtraTreesClassifier(n_estimators=80,min_samples_leaf=4,max_depth=18,
                             class_weight='balanced',random_state=42,n_jobs=4).fit(xs,ys)
    joblib.dump(clf,ROOT/'models/stream.joblib',compress=3)
    export(clf,ROOT/'models/stream.bin')
    export(clf,ASSETS/'stream.bin')
