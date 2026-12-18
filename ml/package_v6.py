"""Build the offline integration zip from an explicit runtime allowlist."""
import json
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
from hashlib import sha256

ROOT=Path(__file__).resolve().parent
REPORT=ROOT/'reports'

def f1(events):
    h,p,r=[sum(e[k] for e in events.values()) for k in ('matches','predicted','references')]
    return 2*h/(p+r)

def compare():
    reports=[json.loads((REPORT/f'compare-v{i}.json').read_text()) for i in (4,5,6)]
    final=reports[-1]
    assert 'watch_holdout' in final
    lines=['# V6 integration evaluation','',
        'The priority is to retain press detection and inhale timing, limit false alarms and improve overlap timing. V6 keeps V4 press proposals and V5 breathing. It adjusts overlapping onsets only with evidence from both sounds.','',
        'The same 50 RDA development files were scored with one-to-one matches within 150 ms. Repeated inspection and model selection on these recordings limit generalization.','',
        '| Metric | V4 | V5 | V6 |','|---|---:|---:|---:|']
    def row(label,fmt):
        lines.append('| '+label+' | '+' | '.join(fmt(r) for r in reports)+' |')
    row('Overall event micro F1',lambda r:f"{f1(r['clean']['events']):.1%}")
    for key in final['clean']['events']:
        row(key.replace('_',' ')+' recall / precision',lambda r:
            ' / '.join(f"{r['clean']['events'][key][metric]:.1%}" for metric in ['recall','precision']))
    for key in ['original','expanded']:
        row(key+' overlap',lambda r:f"{r[key]['paired']}/{r[key]['trials']} ({r[key]['paired']/r[key]['trials']:.1%})")
    for key in ['duration','coordination']:
        row(key+' within 150 ms',lambda r:f"{r['clean'][key]['within_150']}/{r['clean'][key]['eligible']}")
    for key in ['kitchen','mic']:
        row(key+' simulation micro F1',lambda r:f"{f1(r[key]):.1%}")
    row('Control clips triggering',lambda r:str(r['controls']['external_triggered']+
        sum(g['clips_triggering'] for g in r['controls']['original'].values()))+'/79')
    lines.extend(['','## Remaining limitations','',
        'A 100% press recall on 27 references does not imply perfect precision. Two extra press detections remain. Exhale ends matched 61/88. The expanded overlap benchmark reuses February 6 clips at six different delays with randomized levels. Both synthetic benchmarks require a positive overlap and both correctly paired onsets.','',
        'The simulated kitchen condition is particularly weak for breathing. Only 4/29 exhale ends matched. True phone performance, independent spray identification and synchronized vision remain unverified. The default detector is intended for pMDI audio. Do not assume transfer to smartwatch DPI recordings.','',
        '## Confidence','',
        'The exhale-end correction is the only nonidentity confidence mapping. Scores describe emitted events only. Lower Brier scores are better.','',
        '| Event | V6 peak Brier | V6 output Brier |','|---|---:|---:|'])
    for key,e in final['clean']['event_brier'].items():
        lines.append(f"| {key} | {e['frame']:.4f} | {e['event']:.4f} |")
    lines.extend(['','See [V6 counts](compare-v6.json) for the raw results. The raw and calibrated frame Brier subsection describes the shared tree component only.'])
    (REPORT/'v6.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')

def build():
    files = """INTEGRATION.md requirements-integration.txt audio.schema.json detect.py
    audio_only.py acoustics.py refine.py boundaries.py temporal.py experimental_v5.py
    interference.py laptop_test.py fuse_v5.py test_integration.py
    reports/example-v6.json reports/v6.md reports/compare-v6.json
    models/primary.joblib models/refined.joblib models/edges.joblib models/timing.json
    models/exhale_gate.joblib models/v4/primary.joblib models/v4/overlap.npz
    models/v4/rda.npz models/v4/watch.npz models/v4/timing.json
    models/v5/events_aug.npz models/v5/reject.joblib models/v6/timing.json""".split()
    dest=ROOT/'Breez-Audio-V6.zip'
    with ZipFile(dest,'w',ZIP_DEFLATED) as archive:
        for name in files:archive.write(ROOT/name,'Breez-Audio-V6/'+name)
        license_path=ROOT.parent/'.android-tools/publish/LICENSE'
        if license_path.is_file():archive.write(license_path,'Breez-Audio-V6/LICENSE')
    print(dest,dest.stat().st_size,sha256(dest.read_bytes()).hexdigest())

if __name__=='__main__':
    compare()
    build()
