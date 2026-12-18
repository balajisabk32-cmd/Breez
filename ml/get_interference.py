"""Restore the local interference benchmark. Do not distribute the recordings."""
import csv,subprocess
from pathlib import Path
from scipy.io import wavfile

folder=Path(__file__).resolve().parent/'data/distractors'
folder.mkdir(parents=True,exist_ok=True)
def fetch(name,url):
    target=folder/name
    if not target.exists():
        tmp=target.with_suffix('.part')
        subprocess.run(['curl','-fLsS','--retry','2','--max-time','120',url,'-o',str(tmp)],check=True)
        tmp.replace(target)
    if name.endswith('.wav'): wavfile.read(target)
    return target

base='https://raw.githubusercontent.com/karolpiczak/ESC-50/master/'
with fetch('esc50.csv',base+'meta/esc50.csv').open() as handle:
    rows=list(csv.DictReader(handle))
for kind in ['coughing','door_wood_knock','keyboard_typing','clock_tick','sneezing']:
    for row in [r for r in rows if r['category']==kind][:5]:
        name=row['filename']
        if Path(name).name!=name or not name.endswith('.wav'): raise ValueError(name)
        fetch(kind+'-'+name,base+'audio/'+name)
for i in range(10):
    name=f'{i}_jackson_0.wav'
    fetch('speech-'+name,'https://raw.githubusercontent.com/Jakobovski/free-spoken-digit-dataset/master/recordings/'+name)
print('Checked 35 interference recordings')
for split,folds,kinds in [('negative_train','234',['sneezing','coughing']),
                          ('external','5',['sneezing','coughing','door_wood_knock'])]:
    folder=folder.parent/split
    folder.mkdir(exist_ok=True)
    for row in rows:
        name=row['filename']
        if row['fold'] in folds and row['category'] in kinds:
            if Path(name).name!=name or not name.endswith('.wav'): raise ValueError(name)
            fetch(row['category']+'-'+name,base+'audio/'+name)
for i in range(10):
    name=f'{i}_nicolas_1.wav'
    fetch('speech-'+name,'https://raw.githubusercontent.com/Jakobovski/free-spoken-digit-dataset/master/recordings/'+name)
