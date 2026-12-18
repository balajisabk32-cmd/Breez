"""Export the fitted sklearn forest and DSP tables, big-endian for DataInputStream."""
from pathlib import Path
import struct
import joblib
import numpy as np
from scipy.fft import dct
from scipy.signal import firwin
from train import ROOT, mel

ASSETS=ROOT.parent/'android/app/src/main/assets'

def export(forest, path):
    assert list(forest.classes_)==['Drug','Exhale','Inhale','Noise']
    assert forest.n_features_in_ in (85,187)
    path.parent.mkdir(exist_ok=True,parents=True)
    with path.open('wb') as f:
        temporal=forest.n_features_in_==187
        f.write(b'EAR2' if temporal else b'EAR1')
        for table in (np.hanning(200),mel,dct(np.eye(26),type=2,norm='ortho').T[:13],
                      firwin(41,.5,window=('kaiser',5.0))):
            f.write(table.astype('>f8').tobytes())
        f.write(struct.pack('>i',len(forest.estimators_)))
        for estimator in forest.estimators_:
            tree=estimator.tree_
            f.write(struct.pack('>i',tree.node_count))
            for i,idx in enumerate(tree.feature):
                f.write(struct.pack('>h' if temporal else '>b',idx))
                if idx<0:
                    prob=tree.value[i,0]
                    f.write(struct.pack('>4f',*(prob/prob.sum())))
                else:
                    f.write(struct.pack('>dii',tree.threshold[i],tree.children_left[i],tree.children_right[i]))
    print(path,path.stat().st_size)

if __name__=='__main__':
    export(joblib.load(ROOT/'models/event_gate.joblib'), ASSETS/'forest.bin')
