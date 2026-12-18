"""Offline WAV timeline. Detect sound candidates only, never drug delivery or breath holding."""
import argparse,json
from pathlib import Path
import numpy as np
import joblib
from scipy.ndimage import gaussian_filter1d
from acoustics import read,features
from refine import PATH,scores
from boundaries import MODEL as EDGES, descriptors
from interference import GATE,describe
from threadpoolctl import threadpool_limits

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

def load_models(calibrate=True):
    bundle=joblib.load(PATH)
    bundle['support']=joblib.load(PATH.with_name('primary.joblib'))
    bundle['support'].n_jobs=1
    bundle['edges']=joblib.load(EDGES)
    bundle['gate']=joblib.load(GATE)
    if calibrate:
        bundle['timing']=json.loads(PATH.with_name('timing.json').read_text())
    return bundle

def hiss_segments(flat,hi,active):
    # Broadband sustained frication. Require support over most of the interval.
    mask=(flat>.075)&(hi>.085)&active
    return [(a,b) for a,b in spans(mask,3,7) if mask[a:b].mean()>=.65]

def analyze(x,clf):
    if len(x)<4000: raise ValueError('Input must be at least 0.5 s')
    z,db,floor,flat,hi=features(x)
    probs=scores(clf,z)
    with threadpool_limits(2):
        d=descriptors(z)
        edges=gaussian_filter1d(np.array([m.predict_proba(d)[:,1] for m in clf['edges']]),1.8,axis=1)
    support=np.array([p[:,1] for p in clf['support'].predict_proba(z)])
    # Require evidence from both classifiers for a press outside overlapping breaths.
    joint=.65*probs+.35*support
    # A single-label baseline can miss the quieter component in a mixture.
    concurrent=(probs[0]>.35)&(probs[1]>.35)
    joint[:2,concurrent]=probs[:2,concurrent]
    flags=[]
    if np.mean(abs(x)>=.999)>.005: flags.append('clipping')
    if np.max(db)<-75: flags.append('weak_signal')
    if np.percentile(db,95)-np.percentile(db,15)<5: flags.append('low_contrast')
    active=(db>floor+3)&(db>-80)
    events=[]
    def add(name,t,s):
        intercept,slope=clf.get('timing',{}).get(name,[0,1])
        logit=np.log(np.clip(s,1e-6,1-1e-6)/max(1-s,1e-6))
        conf=1/(1+np.exp(-intercept-slope*logit))
        events.append(dict(type=name,t_ms=min(t*10,round(len(x)/8)),conf=round(float(conf),4),
                           frame_score=round(float(s),4)))
    groups=[]
    # Bridge short interruptions in a spray to avoid counting the tail as a second press.
    for k,(prob,label,threshold,gap,n) in enumerate(zip(joint,['actuation','inhale','exhale'],[.33,.30,.29],[21,16,20],[12,19,18])):
        smooth=gaussian_filter1d(prob,3)
        calibrated=gaussian_filter1d(probs[k],3)
        group=[]
        for a,b in spans(smooth>=threshold,gap,n):
            peak=float(smooth[a:b].max())
            if flags or np.mean(active[a:b])<.16 or peak<(.60 if label=='actuation' else .5): continue
            if k==0 and support[0,a:b].max()<.34 and probs[1,a:b].max()<.50: continue
            peak=float(calibrated[a:b].max())
            # Hysteresis recovers quiet edges that fall below the core threshold.
            left=max(0,a-[6,9,13][k])
            right=min(len(db),b+[4,8,2][k])
            while a>left and (smooth[a-1]>.10 or active[a-1]):a-=1
            while b<right and (smooth[b]>.10 or active[b]):b+=1
            def locate(channel,t,left,right):
                lo=max(0,t-left)
                window=edges[channel,lo:t+right+1]
                pos=lo+int(np.argmax(window))
                return (pos if window.max()>.20 else t),float(window.max())
            if k==0:
                mix=probs[1,a:b].max()>.5
                masked=np.median(floor[a:b])>-55
                start,strength=locate(0,a,11,min(b-a-5,42 if mix else 16))
                hiss=hiss_segments(flat[a:b],hi[a:b],active[a:b])
                if not masked and not hiss and peak<.88: continue
                if not masked and peak<.83 and b-a<65 and not mix:continue
                if mix:
                    # A loud breath can mask a second transient. Pool plausible onset times.
                    stop=min(a+38,b-4)
                    w=edges[0,a:stop]+smooth[a:stop]
                    center=a+np.average(np.arange(len(w)),weights=w+.01)
                    a=round(.8*center+.2*start)
                else:a=round(.75*a+.25*start)
            if k==2:
                start,on=locate(1,a,18,18)
                end,off=locate(2,b,18,18)
                if on>.8 and abs(start-a)<10:a=round(.5*a+.5*start)
                if off>.8 and abs(end-b)<10:b=round(.5*b+.5*end)
                # Reduce smoothing tails on sustained, well-isolated breaths.
                if b-a>=80 and not flags:
                    if a>0 and smooth[a]<.20:a+=2
                    if b<len(db) and smooth[b-1]<.20:b-=2
                if clf['gate'].predict_proba([describe(z[a:b])])[0,1]<.32:continue
            group.append((a,b,peak))
            if label=='actuation':
                add(label,a,peak)
                # Distinguish a high-band noise burst from the actuation itself.
                candidates=hiss_segments(flat[a:b],hi[a:b],active[a:b])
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
    # Final partial frame may be shorter than the normal 10 ms hop.
    limit=round(len(x)/8)
    for row in measurements:
        row['end_ms']=min(row['end_ms'],limit)
        if row['quiet_truncated']:
            row['post_quiet_ms']=limit-row['quiet_start_ms']
    for event in events:
        if 'end_ms' in event:event['end_ms']=min(event['end_ms'],limit)
    return dict(schema_version='1.0',source='audio',time_origin='wav_start',analysis_rate_hz=8000,
                duration_ms=round(len(x)/8),noise_floor_db=round(float(np.median(floor)),2),quality_flags=flags,
                confidence_kind='event_timing_150ms' if 'timing' in clf else 'frame_score',
                adaptive_floor_db_per_second=[round(float(np.median(floor[i:i+100])),2)
                                              for i in range(0,len(floor),100)],
                breath_heard=bool(breaths),events=sorted(events,key=lambda e:e['t_ms']),
                inhales=measurements,press_intervals_ms=[[a*10,min(b*10,limit)] for a,b,s in presses],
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
