"""Score independent WAV sessions. Never use these records in training."""
import argparse
import hashlib
import json
from pathlib import Path
from acoustics import read, CLASSES
from audio_only import load_models
from bench_audio import metrics

def sessions(manifest):
    root=manifest.resolve().parent
    used=set()
    for record in json.loads(manifest.read_text(encoding='utf-8')):
        path=(root/record['wav']).resolve()
        if not path.is_relative_to(root) or path.suffix.lower()!='.wav':
            raise ValueError('WAV must be inside the manifest directory')
        x=read(path)
        digest=hashlib.sha256(x.tobytes()).hexdigest()
        if digest in used:raise ValueError('Duplicate recording')
        used.add(digest)
        if record.get('annotation_complete') is not True:
            raise ValueError('Only fully annotated sessions may be scored')
        device=record['device']
        distance=record['distance_cm']
        if not device or not 0<distance<10000:raise ValueError('Check device and distance')
        labels=[]
        for e in record['events']:
            a,b=round(e['start_ms']*8),round(e['end_ms']*8)
            if not 0<=a<b<=len(x) or e['class'] not in CLASSES:
                raise ValueError('Invalid event interval or class')
            labels.append((a,b,e['class']))
        yield (device,distance),(digest,x,labels)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest',type=Path)
    data={}
    for key,row in sessions(parser.parse_args().manifest):data.setdefault(key,[]).append(row)
    if not data:parser.error('No recordings supplied')
    models={v:load_models(version=v) for v in ['v4','v5','v6']}
    print(json.dumps([dict(device=d,distance_cm=cm,files=len(rows),
                  scores={v:metrics(rows,m)[0] for v,m in models.items()})
                  for (d,cm),rows in data.items()],indent=2))

if __name__=='__main__':main()
