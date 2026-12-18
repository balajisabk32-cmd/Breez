"""Offline comparison only. Requires epoch 31 ONNX and external weights in data/."""
import json, hashlib
from collections import defaultdict
import numpy as np
import onnxruntime as ort
from scipy.signal import resample_poly
from scipy.special import softmax
from scipy.ndimage import gaussian_filter1d
from acoustics import ROOT,DEV,TEST,records
from audio_only import spans

def model():
    for name,sha in [('breath31.onnx','2bac8c21069418cc6bd1fee851b42be0ed1d72f8'),
                     ('best_model_epoch_31.onnx.data','f18fe682b2f38db5340cd6f86eed5819c331fe07')]:
        b=(ROOT/'data'/name).read_bytes()
        assert hashlib.sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()==sha
    opt=ort.SessionOptions()
    opt.intra_op_num_threads=3
    return ort.InferenceSession(str(ROOT/'data/breath31.onnx'),opt,providers=['CPUExecutionProvider'])

def predict(x,session):
    samples=resample_poly(x,441,80).astype('f')
    length=154350
    times=np.arange(0,len(samples),441)
    scores=np.zeros((len(times),3))
    weights=np.zeros(len(times))
    last=max(0,len(samples)-length)
    for start in list(range(0,last,length//2))+[last]:
        segment=samples[start:start+length]
        inp=np.pad(segment,(0,length-len(segment)))
        logits=session.run(None,{'audio_input':inp})[0][0]
        probs=softmax(logits,axis=1)
        grid=np.arange(len(probs))*512+start
        valid=(times>=start)&(times<start+length)
        w=np.interp(times[valid],grid,np.hanning(len(probs))+.05)
        weights[valid]+=w
        for j in range(3):scores[valid,j]+=w*np.interp(times[valid],grid,probs[:,j])
    return gaussian_filter1d(scores/weights[:,None],3,axis=0)

def main():
    session=model()
    baseline=json.loads((ROOT/'reports/predictions-v6.json').read_text())
    results={k:defaultdict(lambda:[0,0,0]) for k in ['V6','epoch31','V6_end_blend']}
    for i,(name,x,ann) in enumerate(records([DEV,TEST])):
        probs=predict(x,session)
        labels=probs.argmax(1)
        for j,c in enumerate(['Exhale','Inhale']):
            intervals=spans(labels==j,16,18)
            for side,edge in enumerate(['start','end']):
                key=c.lower()+'_'+edge
                ref=sorted(row[side]/8 for row in ann if row[2]==c)
                v6=[e['t_ms'] for e in baseline[name]['events'] if e['type']==key]
                ext=[pair[side]*10 for pair in intervals]
                blended=list(v6)
                if key=='exhale_end':
                    for idx,t in enumerate(v6):
                        near=[s for s in ext if abs(t-s)<=300]
                        if len(near)==1:blended[idx]=round((near[0]+t)/2)
                for k,preds in zip(results,[v6,ext,blended]):
                    counts=results[k][key]
                    counts[1]+=len(preds)
                    counts[2]+=len(ref)
                    remaining=list(ref)
                    for t in sorted(preds):
                        while remaining and remaining[0]<t-150:remaining.pop(0)
                        if remaining and remaining[0]<=t+150:
                            counts[0]+=1
                            remaining.pop(0)
        if i%10==9:print(i+1,flush=True)
    assert i==49
    report=dict(files=i+1,columns=['hits','predicted','references'],results=results)
    print(json.dumps(report))
    (ROOT/'reports/external-breathing.json').write_text(json.dumps(report,indent=2))

if __name__=='__main__':main()
