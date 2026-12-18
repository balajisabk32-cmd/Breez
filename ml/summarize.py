"""Summarize paired offline benchmarks without treating correlated trials as independent."""
import json
from acoustics import ROOT

folder = ROOT/'reports'

def read(name):
    return json.loads((folder/name).read_text())

def rates(m):
    return ' / '.join(f"{100*m[k]:.1f}%" if m[k] is not None else '—' for k in ['recall','precision'])

def pooled(stats):
    h,n,p = [sum(m[key] for m in stats.values()) for key in ['matches','references','predicted']]
    return f'{h}/{n} references, {p} predicted, micro F1 {200*h/(n+p):.1f}%'

def main():
    a,b = read('compare-v3.json'),read('compare-v4.json')
    proxy = read('proxies.json')
    lines = ['# Breez offline comparison','',
        'Each event matches at most one reference within 150 ms. The 50 RDA recordings from February 5 and 6 were excluded from training but inspected during development. Results are exploratory. Micro F1 counts starts and ends separately.','',
        '## RDA recordings','',
        '| Event | v3 recall / precision | v4 recall / precision | v3 → v4 matches | v3 → v4 Brier ↓ |',
        '|---|---|---|---|---|']
    for k,x in a['clean']['events'].items():
        y = b['clean']['events'][k]
        assert x['references']==y['references']
        scores = ' → '.join(f"{r['clean']['event_brier'][k]['event']:.4f}" for r in (a,b))
        lines.append(f"| {k} | {rates(x)} | {rates(y)} | {x['matches']} → {y['matches']} of {x['references']} | {scores} |")
    for v,r in zip(['v3','v4'],[a,b]):
        lines.extend(['',v+' scored '+pooled(r['clean']['events'])+'.'])
    boot = read('bootstrap.json')
    for key,r in [('before',a),('after',b)]:
        totals = [sum(m[k] for m in r['clean']['events'].values()) for k in ('matches','predicted','references')]
        assert totals==boot[key], 'Regenerate the paired bootstrap from matching predictions'
    low,high = boot['interval_points']
    lines.extend(['',f"The change was {boot['delta_points']:+.1f} percentage points. The descriptive 95% interval from 10,000 paired file resamples runs from {low:+.1f} to {high:+.1f} points. It includes zero. This does not account for tuning on the same files or repeated speakers."])
    lines.extend(['','Brier scores cover emitted events only. v4 retains the press peak and calibrates breath timing. A lower score indicates less squared error.','',
        '| Timing or control | v3 | v4 |','|---|---|---|'])
    for k in ['duration','coordination']:
        vals = [r['clean'][k] for r in (a,b)]
        lines.append('| '+k+' within 150 ms | '+' | '.join(f"{v['within_150']}/{v['eligible']} ({v['matched']} scored)" for v in vals)+' |')
    for k in ['original','expanded']:
        lines.append('| '+k+' paired onsets | '+' | '.join(f"{r[k]['paired']}/{r[k]['trials']}" for r in (a,b))+' |')
    for r in (a,b):
        c = r['controls']
        r['triggered'] = c['external_triggered']+sum(d['clips_triggering'] for d in c['original'].values())
    lines.extend([f"| Control clips triggering | {a['triggered']}/79 | {b['triggered']}/79 |",
        f"| Kitchen-only markers in 100 seconds | {a['controls']['kitchen_markers']} | {b['controls']['kitchen_markers']} |",'',
        'Both overlap checks reuse February 6 clips. The original uses delays from 0 to 300 ms. The expanded check uses −250, −100, 0, 100, 250 and 400 ms with variable gain and a simulated mic on alternating trials. A hit requires a scored pair with positive overlap and both onsets within tolerance.','',
        '## Simulations on February 6','',
        '| Condition | v3 | v4 |','|---|---|---|'])
    for k in ['kitchen','mic']:
        lines.append(f'| {k} | {pooled(a[k])} | {pooled(b[k])} |')
    lines.extend([f"| Mic, gain control and quantization | {pooled(proxy['v3'])} | {pooled(proxy['v4'])} |",'',
        'Matched references by event are shown below.','',
        '| Event | Kitchen v3 → v4 | Mic v3 → v4 | Mic with gain control v3 → v4 |',
        '|---|---|---|---|'])
    for key in a['clean']['events']:
        cells = []
        for left,right in [(a['kitchen'],b['kitchen']),(a['mic'],b['mic']),(proxy['v3'],proxy['v4'])]:
            cells.append(f"{left[key]['matches']} → {right[key]['matches']} of {left[key]['references']}")
        lines.append('| '+key+' | '+' | '.join(cells)+' |')
    lines.extend(['',
        'The standalone hiss rule located both boundaries within 50 ms for '+str(proxy['standalone_hiss_50_each']['burst'])+'/50 synthetic broadband bursts. It triggered on '+str(proxy['standalone_hiss_50_each']['click_only'])+'/50 isolated clicks. This cannot validate real spray or medication delivery. No simulation measures 15 cm phone performance.','',
        '## DPI-Watch','',
        'The dedicated breathing model trained on subjects 1–5. Only subjects 6 and 7 (21 files) are used below. The default detectors have no watch training.','',
        '| Event | v3 recall / precision | v4 recall / precision | Watch model recall / precision | Watch matches |','|---|---|---|---|---|'])
    for k,m in b['watch_adapted'].items():
        lines.append(f"| {k} | {rates(a['watch_holdout'][k])} | {rates(b['watch_holdout'][k])} | {rates(m)} | {m['matches']}/{m['references']} |")
    lines.extend(['','A dash means no predictions. The watch mode suppresses pMDI presses. See [v3](compare-v3.json), [v4](compare-v4.json) and [simulated checks](proxies.json) for counts and the full 71-file transfer test.'])
    (folder/'comparison.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')

if __name__=='__main__':
    main()
