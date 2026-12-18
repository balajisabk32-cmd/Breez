"""Build the team-facing evaluation from the saved, reproducible benchmarks."""
import json
from acoustics import ROOT,DEV,TEST
folder=ROOT/'reports'
def load(name):
    return json.loads((folder/(name+'.json')).read_text())

def summary():
    old,new=load('baseline-v2'),load('audio-only')
    val,external=load('validation'),load('external')
    days=[DEV,TEST]
    for day in days:assert val[day]['events']==new[day]
    lines=['# Offline demo evaluation','',
        '50 RDA files from February 5 and 6. These dates were inspected during development. '
        'Matches require one prediction per annotation within 150 ms. Previous results use v2 on the same recordings.','',
        '| Event | Previous hits / predictions | Current hits / predictions | Reference count | Recall | Precision |',
        '|---|---:|---:|---:|---:|---:|']
    for k in new[DEV]:
        def total(source,key):return sum(source[day][k][key] for day in days)
        h,p,r=[total(new,t) for t in ['matches','predicted','references']]
        lines.append(f"| {k} | {total(old,'matches')} / {total(old,'predicted')} | {h} / {p} | {r} | {h/r:.1%} | {h/p:.1%} |")
    key='both_onsets_within_150ms'
    lines+=['',f"Both synthetic onsets matched in {new['synthetic'][key]} of 21 trials, previously {old['synthetic'][key]}. "
        'These mixtures reuse RDA clips and only test presses 0 to 300 ms after inhale onset.','',
        '| Timing measure | Date | Eligible | Scored | Within 150 ms | Median absolute error | 90th percentile error |',
        '|---|---|---:|---:|---:|---:|---:|']
    for task in ['duration','coordination']:
        for day in days:
            d=val[day][task]
            lines.append(f"| {task} | {day} | {d['eligible']} | {d['matched']} | {d['within_150']} | {d['median_absolute_ms']:.0f} ms | {d['p90_absolute_ms']:.0f} ms |")
    lines+=['','Errors summarize scored cases only. Eligibility and pairing rules are in [the guide](../AUDIO_ONLY.md).',
        '','## Event confidence','','Brier score on emitted events, weighted by prediction count. Lower is better. Misses are measured by recall above.','',
        '| Event | Frame peak | Event estimate |','|---|---:|---:|']
    for k in new[DEV]:
        w=[val[d]['event_brier'][k] for d in days]
        def mean(key):return sum(r['n']*r[key] for r in w)/sum(r['n'] for r in w)
        lines.append(f"| {k} | {mean('frame'):.4f} | {mean('event'):.4f} |")
    lines+=['','## Perturbations and independent checks','',
            '| Event | Kitchen mix hits / references | Simulated mic hits / references | DPI-Watch hits / references |',
            '|---|---:|---:|---:|']
    for k in new[DEV]:
        def counts(src):
            return f"{src[k]['matches']} / {src[k]['references']}" if k in src else 'Excluded'
        lines.append(f"| {k} | {counts(new['stress'])} | {counts(val['mic_response'])} | {counts(external['watch_breathing'])} |")
    lines+=['','Both simulated conditions use February 6. The 71 DPI-Watch files use a different device and inhaler. '
        'Transfer failed. Watch activation was excluded because it is a different mechanism. No test represents phone distance.','']
    for group,data,field in [('Original controls including synthetic taps',val['interference'],'clips_triggering'),('New external controls',external['external'],'triggered')]:
        lines.append(f"- {group} triggered on {sum(x[field] for x in data.values())} of {sum(x['clips'] for x in data.values())} clips.")
    h=external['hiss_controls_per_30']
    lines+= [f"- The hiss rule alone fired on {h['noise']}/30 noise bursts, {h['tone']}/30 tones and {h['click']}/30 clicks. Real spray precision remains unknown.",
        f"- Kitchen audio alone yielded {sum(new['kitchen_100s_false_events'].values())} event markers over 100 seconds.",'',
        'See [event counts](audio-only.json), [timing, frame scores and interference](validation.json) and [external checks](external.json).']
    (folder/'accuracy.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')

if __name__=='__main__':summary()
