"""Exploratory PRISM ONNX check. Training membership unknown. No model changes."""
import json
import numpy as np
import onnxruntime as ort
from scipy.fft import rfft,dct
from scipy.signal import savgol_filter
from threadpoolctl import threadpool_limits
from acoustics import ROOT,records,DEV,TEST
from audio_only import spans

def features(x):
    def frames(y,w):
        return np.lib.stride_tricks.sliding_window_view(y,w)[::64]
    x=x.astype('f')
    S=abs(rfft(frames(np.pad(x,128),256)*np.hanning(257)[:-1],axis=1)).astype('f')
    m=np.linspace(.75,15+np.log(4)*27/np.log(6.4),130)
    hz=np.where(m<15,m*1000/15,1000*np.exp((m-15)*np.log(6.4)/27))
    slope=(np.arange(129)[:,None]*31.25-hz[:-1])/np.diff(hz)
    mel=(np.maximum(0,np.minimum(slope[:,:-1],1-slope[:,1:]))*2/(hz[2:]-hz[:-2])).astype('f')
    db=10*np.log10(np.maximum(S**2@mel,1e-10))
    mf=dct(np.maximum(db,db.max()-80),axis=1,norm='ortho')[:,:40]
    centroid=(S@np.arange(129))/np.maximum(S.sum(1),1e-12)/128
    p=np.maximum(S**2,1e-10)
    flat=np.exp(np.log(p).mean(1))/p.mean(1)
    roll=np.argmax(S.cumsum(1)>=.85*S.sum(1,keepdims=True),axis=1)/128
    z=frames(np.pad(x,1024,mode='edge'),2048)
    zcr=np.count_nonzero(np.diff(z< -1e-10,axis=1),axis=1)/2048
    return np.column_stack([mf,savgol_filter(mf,9,1,deriv=1,axis=0),
        savgol_filter(mf,9,2,deriv=2,axis=0),centroid,flat,roll,zcr]).astype('f')

def count(refs,pred):
    hits=0
    refs=sorted(refs)
    for p in pred:
        while refs and refs[0]<p-150:refs.pop(0)
        if refs and refs[0]<=p+150:
            hits+=1
            refs.pop(0)
    return hits

def main():
    opt=ort.SessionOptions()
    opt.intra_op_num_threads=2
    s=ort.InferenceSession(str(ROOT/'data/prism_inhaler_cnn.onnx'),opt)
    v6=json.loads((ROOT/'reports/predictions-v6.json').read_text())
    results={k:np.zeros(3,int) for k in ['V6','PRISM','V6_with_PRISM_confirmation']}
    for f,x,ann in records([DEV,TEST]):
        w=np.lib.stride_tricks.sliding_window_view(features(x),25,axis=0)[::2].transpose(0,2,1)
        labels=s.run(None,{'features':np.ascontiguousarray(w)})[0].argmax(1)
        ref=[a/8 for a,b,c in ann if c=='Drug']
        orig=[e['t_ms'] for e in v6[f]['events'] if e['type']=='actuation']
        # Group successive overlapping Drug windows. Their first window starts the interval.
        ext=[a*16 for a,b in spans(labels==0,11,1)]
        confirmed=[t for t in orig if any(abs(t-u)<=150 for u in ext)]
        for k,p in zip(results,[orig,ext,confirmed]):
            results[k]+=[count(ref,p),len(p),len(ref)]
    out=dict(columns=['hits','predicted','references'],results={k:v.tolist() for k,v in results.items()})
    print(out)
    (ROOT/'reports/external-prism.json').write_text(json.dumps(out,indent=2))

if __name__=='__main__':
    with threadpool_limits(1):main()
