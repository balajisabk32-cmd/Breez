"""Run the exact Android Java engine on WAV files, or run its desktop tests."""
import argparse, csv, io, json, os, struct, subprocess, zipfile
import numpy as np
from pathlib import Path
from scipy.io import wavfile
from check_audio import read_audio
from train import ROOT, model, features
from export_android import ASSETS, export
import joblib

ANDROID=ROOT.parent/'android'
BUILD=ANDROID/'build/jvm'
SRC=ANDROID/'app/src/main/java/org/breez/ear'
FOREST=ASSETS/'forest.bin'

def jdk(tool):
    return str(Path(os.environ['JAVA_HOME'])/'bin'/tool) if os.environ.get('JAVA_HOME') else tool

def compile_engine():
    BUILD.mkdir(exist_ok=True,parents=True)
    subprocess.run([jdk('javac'),'-d',BUILD,ANDROID/'Replay.java',SRC/'Forest.java',SRC/'InhalerDetector.java'],check=True)

def run(rows,forest=FOREST):
    request=b''.join(struct.pack('>iii',len(x),rate,block)+x.astype('<i2').tobytes() for x,rate,block in rows)
    out=subprocess.run([jdk('java'),'-cp',BUILD,'Replay',forest],input=request,stdout=subprocess.PIPE,check=True)
    result=[json.loads(line) for line in out.stdout.splitlines()]
    assert len(result)==len(rows)
    return result

def validate(stream=False,date='2018-02-05'):
    # Reserve one complete recording date before fitting the test forest.
    cache=np.load(ROOT/'data/rda_features.npz')
    mask=cache['metadata'][:,4]!=date
    tmp=BUILD/'heldout.bin'
    if stream:
        tmp=ROOT/'models/stream.bin'
    else:
        export(model().fit(cache['X'][mask],cache['y'][mask]),tmp)
    refs={}
    with (ROOT/'data/rda/events_ms.csv').open() as f:
        for r in csv.DictReader(f):
            if date not in r['file']: continue
            dest=refs.setdefault(r['file'],[])
            label=r['class']
            if label=='Drug': dest.append(('actuation',float(r['start_ms'])))
            if label in ['Inhale','Exhale']:
                for edge in ('start','end'):
                    dest.append((label.lower()+'_'+edge,float(r[edge+'_ms'])))
    with zipfile.ZipFile(ROOT/'data/rda-benchmark.zip') as z:
        names={'/'.join(n.split('/')[-2:]):n for n in z.namelist() if n.endswith('.wav')}
        audio=[read_audio(io.BytesIO(z.read(names[f]))) for f in refs]
    blocks=[s[i:i+4000] for s in audio[:6] for i in range(0,len(s)-3999,4000)]
    classifier=joblib.load(ROOT/'models'/('stream.joblib' if stream else 'event_gate.joblib'))
    expected=classifier.predict_proba(np.stack([features(b,temporal=stream) for b in blocks]))
    actual=run([(b,8000,0) for b in blocks],tmp if stream else FOREST)
    delta=float(np.max(np.abs(expected-actual)))
    print('Parity',len(blocks),'windows, maximum score error',delta,flush=True)
    assert delta<1e-5
    from scipy.signal import resample_poly
    x=np.clip(np.rint(resample_poly(audio[0].astype(float),2,1)),-32768,32767).astype('int16')
    a,b,c=run([(x,16000,137),(x,16000,len(x)),(np.zeros(32000),16000,103)],tmp)
    assert a==b and a and not c
    print('16 kHz chunk independence and silence OK')
    pred=run([(x,8000,311) for x in audio],tmp)
    summary={'held_out_date':date,'recordings':len(audio),'parity_windows':len(blocks),'max_score_error':delta}
    for name in ['actuation','inhale_start','inhale_end','exhale_start','exhale_end']:
        hits=total=count=0
        for ref,events in zip(refs.values(),pred):
            times=sorted(t for k,t in ref if k==name)
            guesses=sorted(e['t_ms'] for e in events if e['type']==name)
            total+=len(times);count+=len(guesses)
            # One-to-one chronological matches within 150 ms.
            i=j=0
            while i<len(times) and j<len(guesses):
                diff=guesses[j]-times[i]
                if abs(diff)<=150:
                    hits+=1;i+=1;j+=1
                elif diff<0:j+=1
                else:i+=1
        summary[name]=dict(hits=hits,reference=total,predicted=count,recall=hits/total if total else None,
                           precision=hits/count if count else None)
    print(json.dumps(summary,indent=2))
    tag=('-stream-'+date) if stream else ('-base-'+date)
    (ROOT/'reports'/('continuous'+tag+'.json')).write_text(json.dumps(summary,indent=2))
    (ROOT/'reports'/('replay'+tag+'.json')).write_text(json.dumps(dict(zip(refs,pred)),indent=2))

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('wav',nargs='?',type=Path)
    parser.add_argument('--out',type=Path)
    parser.add_argument('--validate',action='store_true')
    parser.add_argument('--stream',action='store_true')
    parser.add_argument('--date',choices=['2018-02-05','2018-02-06'],default='2018-02-05')
    args=parser.parse_args()
    compile_engine()
    if args.validate: validate(args.stream,args.date)
    elif args.wav:
        rate,x=wavfile.read(args.wav)
        if rate not in (8000,16000) or x.ndim!=1 or x.dtype!=np.int16:
            x=read_audio(args.wav);rate=8000
        events=run([(x,rate,320)],ROOT/'models/stream.bin' if args.stream else FOREST)[0]
        output=json.dumps(dict(events=events,breath_heard=any(e['type']=='inhale_start' for e in events)),indent=2)
        if args.out: args.out.write_text(output)
        else: print(output)
    else: parser.error('provide a WAV file or --validate')
