"""Opt-in V5 boundary estimates. The existing v4 weights are read only."""
import joblib
import numpy as np
from scipy.ndimage import gaussian_filter1d
from acoustics import ROOT
from temporal import infer

DIR = ROOT/'models/v5'

def load():
    with np.load(DIR/'events_aug.npz') as weights:
        return dict(weights), joblib.load(DIR/'reject.joblib')

def predict(x, net):
    # Match training context. Blend overlapping windows to downweight crop edges.
    n = (len(x)+79)//80
    total = np.zeros((8,n))
    weights = np.zeros(n)
    last = max(0,n-300)
    for start in list(range(0,last,150))+[last]:
        scores = infer(x[start*80:(start+300)*80],net)
        w = .05+np.hanning(scores.shape[1])
        sl = slice(start,start+len(w))
        total[:,sl] += scores*w
        weights[sl] += w
    return total/weights

def boundary(scores, anchor, left, right, strength=.75):
    if anchor<=0 or anchor>=len(scores):
        return anchor
    lo = max(0,anchor-left)
    band = gaussian_filter1d(scores[lo:anchor+right+1],2)
    j = int(band.argmax())
    if band[j]<.36:
        return anchor
    # Average a single local peak rather than letting separated peaks cancel.
    start = max(0,j-8)
    w = band[start:j+9]**2
    peak = lo+start+np.average(np.arange(len(w)),weights=w)
    return round(anchor+strength*(peak-anchor))

def adapt(joint, scores, floor):
    # In louder environments require more temporal evidence to lower the gate.
    noisy = np.clip((floor+70)/20,0,1)
    blend = (.30+.23*noisy)*np.array([[.65],[.42],[1.]])
    state = scores[5:]
    fused = joint*(1-blend)+state*blend
    bias = noisy*(.035-.10*state)
    return np.clip(fused-bias,0,1)

def exhale_end(heads, b, db, floor):
    """Follow the learned offset and discount low-energy reverberation."""
    end = boundary(heads[4],b,55,32,.9)
    if b==len(db) or end<25:
        return end
    level = gaussian_filter1d(db-floor,3)
    peak = np.percentile(level[max(0,end-80):end],90)
    # Back up only during a sustained decline, capped at 120 ms.
    lower = end-12
    while end>lower and level[end-1]<max(4,.30*peak) and heads[7,end-1]<.5:
        end-=1
    return end
