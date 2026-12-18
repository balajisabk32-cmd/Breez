"""Offline WAV timeline. Detect sound candidates only, never drug delivery or breath holding."""
import argparse,json
from pathlib import Path
import numpy as np
import joblib
from scipy.ndimage import gaussian_filter1d
from acoustics import MODEL,read,features

def spans(mask,gap,minimum):
    bounds=np.flatnonzero(np.diff(np.r_[0,mask.astype(int),0])).reshape(-1,2)
    joined=[]
    for a,b in bounds.tolist():
        if joined and a-joined[-1][1]<=gap: joined[-1][1]=b
        else: joined.append([a,b])
    return [(a,b) for a,b in joined if b-a>=minimum]

def measure(presses,breaths,quiet):
    rows=[]
    for a,b,s in breaths:
        choices=[p for p in presses if a-200<=p[0]<=min(b+60,a+300)]
        entry=dict(start_ms=a*10,end_ms=b*10,duration_ms=(b-a)*10,quiet_start_ms=None,
                   post_quiet_ms=None,quiet_truncated=False,press_delta_ms=None,
                   overlap_ms=None,coordination='no_match')
        if b<len(quiet):
            # Allow 200 ms of acoustic decay. Never include that decay in the quiet interval.
            start=b
            while start<min(len(quiet),b+20) and not quiet[start]: start+=1
            stop=start
            while stop<len(quiet) and quiet[stop]: stop+=1
            if stop>start:
                entry.update(quiet_start_ms=start*10,post_quiet_ms=(stop-start)*10,
                             quiet_truncated=stop==len(quiet))
        if a==0 or b==len(quiet):
            entry.update(duration_ms=None,coordination='truncated')
        elif choices:
            entry['coordination']='ambiguous'
            if len(choices)==1:
                p,q,c=choices[0]
                competing=sum(u-200<=p<=min(v+60,u+300) for u,v,_ in breaths)
                if competing==1 and c>=.45 and s>=.45 and p>0:
                    delta=(p-a)*10
                    entry.update(press_delta_ms=delta,overlap_ms=max(0,min(b,q)-max(a,p))*10,
                                 coordination='press_first' if delta < -150 else
                                 'breath_first' if delta>150 else 'order_uncertain')
        rows.append(entry)
    return rows

def load_models():
    models=[joblib.load(p) for p in (MODEL.with_name('primary.joblib'),MODEL)]
    for m in models: m.n_jobs=1
    return models

def analyze(x,clf):
    if len(x)<4000: raise ValueError('Input must be at least 0.5 s')
    z,db,floor,flat,hi=features(x)
    primary,overlap=[np.array([p[:,1] for p in m.predict_proba(z)]) for m in clf]
    probs=primary.copy()
    # Require the primary detector to support a press. Use the mix-trained
    # model for breath evidence near a simultaneous press.
    probs[0]=.8*primary[0]+.2*overlap[0]
    probs[1]=np.where(probs[0]>.25,np.maximum(primary[1],overlap[1]),primary[1])
    flags=[]
    if np.mean(abs(x)>=.999)>.005: flags.append('clipping')
    if np.max(db)<-75: flags.append('weak_signal')
    if np.percentile(db,95)-np.percentile(db,15)<5: flags.append('low_contrast')
    active=(db>floor+3)&(db>-80)
    events=[]
    def add(name,t,s):
        events.append(dict(type=name,t_ms=t*10,conf=round(float(s),4)))
    groups=[]
    # Bridge short interruptions in a spray to avoid counting the tail as a second press.
    for prob,label,threshold,gap,n in zip(probs,['actuation','inhale','exhale'],[.32,.38,.40],[22,17,15],[7,19,18]):
        smooth=gaussian_filter1d(prob,3)
        group=[]
        for a,b in spans(smooth>=threshold,gap,n):
            peak=float(smooth[a:b].max())
            if flags or np.mean(active[a:b])<.2 or peak<.45: continue
            group.append((a,b,peak))
            if label=='actuation':
                add(label,a,peak)
                # Distinguish a high-band noise burst from the actuation itself.
                hiss=(flat[a:b]>.055)&(hi[a:b]>.08)&active[a:b]
                candidates=spans(hiss,3,6)
                if candidates:
                    i,j=max(candidates,key=lambda r:r[1]-r[0])
                    events.append(dict(type='hiss_candidate',t_ms=(a+i)*10,end_ms=(a+j)*10))
            else:
                add(label+'_start',a,peak);add(label+'_end',b,peak)
        groups.append(group)
    presses,breaths,out=groups
    quiet=gaussian_filter1d(db,2)<=floor+6
    for group in groups:
        for a,b,_ in group: quiet[a:b]=False
    measurements=measure(presses,breaths,quiet)
    for row in measurements:
        next_times=[a*10 for a,b,s in breaths+out if a*10>=row['end_ms']]
        row['next_breath_ms']=min(next_times,default=None)
    return dict(noise_floor_db=round(float(np.median(floor)),2),quality_flags=flags,
                adaptive_floor_db_per_second=[round(float(np.median(floor[i:i+100])),2)
                                              for i in range(0,len(floor),100)],
                breath_heard=bool(breaths),events=sorted(events,key=lambda e:e['t_ms']),
                inhales=measurements,press_intervals_ms=[[a*10,b*10] for a,b,s in presses],
                unscored=bool(flags) or not any(r['press_delta_ms'] is not None for r in measurements))

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('wav',type=Path)
    parser.add_argument('--out',type=Path)
    args=parser.parse_args()
    if args.out and args.out.resolve()==args.wav.resolve(): parser.error('Use a separate JSON output')
    result=analyze(read(args.wav),load_models())
    output=json.dumps(result,indent=2,allow_nan=False)
    if args.out: args.out.write_text(output)
    print(output)

if __name__=='__main__':main()
