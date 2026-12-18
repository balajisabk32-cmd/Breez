"""Associate an audio timeline with plan.md vision events without modifying either."""
import argparse
import json
from pathlib import Path
from statistics import median

def fuse(audio, vision, session_id, wav_start_ms):
    out = dict(audio=audio,vision=vision,session_id=session_id,wav_start_ms=wav_start_ms,
               associations=[],status='audio_only')
    if not vision or vision.get('status')!='ok':
        return out
    error = vision.get('sync_error_ms')
    if (not session_id or session_id!=vision.get('session_id') or vision.get('source')!='vision'
            or vision.get('sync_valid') is not True or type(error) is not int or error<0
            or type(wav_start_ms) is not int or audio.get('time_origin')!='wav_start'):
        out['status']='unaligned'
        return out
    frames = [e for e in vision['events'] if e.get('quality')=='good']
    presses = [e for e in frames if e['type']=='press_candidate'
               and e['start_ms']<=e['t_ms']<=e['end_ms']]
    times = [e['t_ms']+wav_start_ms for e in audio['events'] if e['type']=='actuation']
    margin = 150+error
    pairs = [(i,j) for i,t in enumerate(times) for j,p in enumerate(presses)
             if p['start_ms']-margin<=t<=p['end_ms']+margin]
    out['status']='separate'
    ambiguous=False
    for i,j in pairs:
        if sum(a==i or b==j for a,b in pairs)!=1:
            ambiguous=True
            continue
        near = [e for e in frames if abs(e['t_ms']-times[i])<=250]
        if any(e['type']=='hand_near_trainer' and e.get('value') is False for e in near):
            ambiguous=True
            continue
        pitch = [e['value'] for e in near if e['type']=='head_pitch' and e.get('unit')=='deg']
        out['associations'].append(dict(audio_session_ms=times[i],visual_press=presses[j],
            head_pitch_deg=median(pitch) if len(pitch)>=3 else None,
            hand_near_trainer=True if any(e['type']=='hand_near_trainer' and
                                          e.get('value') is True for e in near) else None))
    if ambiguous:out['status']='ambiguous'
    elif out['associations']:out['status']='associated'
    return out

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('audio',type=Path)
    parser.add_argument('vision',type=Path)
    parser.add_argument('--session-id',required=True)
    parser.add_argument('--wav-start-ms',type=int,required=True)
    args=parser.parse_args()
    print(json.dumps(fuse(json.loads(args.audio.read_text()),json.loads(args.vision.read_text()),
                          args.session_id,args.wav_start_ms),indent=2,allow_nan=False))
