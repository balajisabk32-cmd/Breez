"""Offline vision event producer for Breez. Live camera access is opt-in."""
import argparse
import sys
import json
import time
from pathlib import Path
import cv2 as cv
import numpy as np
from press_motion import HERE, Markers, Flow, Cycle

def blank(frame):
    # A virtual feed or closed privacy shutter can return valid black buffers.
    gray=cv.cvtColor(frame,cv.COLOR_BGR2GRAY)
    return np.count_nonzero(gray>8)<gray.size*.002

class LiveFeed:
    """Apply the same exposure correction to setup, preview and tracking."""
    def __init__(self,cap,lock=None):
        self.cap=cap
        self.lock=lock
        self.frames=0
        self.gain=None
        self.dim=False

    def read(self):
        ok,frame=self.cap.read()
        self.frames+=1
        if not ok or blank(frame):
            self.gain=None
            self.dim=False
            return ok,frame
        gray=cv.cvtColor(frame[::6,::6],cv.COLOR_BGR2GRAY)
        level=float(np.percentile(gray,95))
        target=min(16.,155/max(level,1)) if level<120 else 1.
        if self.gain is None or target<self.gain*.6:self.gain=target
        elif abs(target-self.gain)>.12*self.gain:self.gain+=.12*(target-self.gain)
        self.dim=self.gain>1.2
        if self.dim:
            if self.gain>4:frame=cv.GaussianBlur(frame,(3,3),.7)
            frame=cv.convertScaleAbs(frame,alpha=self.gain)
        if self.frames in (5,25,60,120):
            print('Camera frame',self.frames,'brightness (median, 95th percentile)',
                  np.percentile(cv.cvtColor(frame,cv.COLOR_BGR2GRAY),[50,95]),
                  file=sys.stderr,flush=True)
        return True,frame

    def release(self):
        self.cap.release()
        if self.lock is not None:
            self.lock.close()
            self.lock=None

    def get(self,prop):
        return self.cap.get(prop)

def camera_source(index):
    if sys.platform!='win32':
        return LiveFeed(cv.VideoCapture(index))
    from windows_cameras import names
    devices=names()
    print('Windows cameras:',list(enumerate(devices)),flush=True)
    if devices and not 0<=index<len(devices):
        raise ValueError('Select an available --camera number')
    name=devices[index] if devices else str(index)
    # Keep the two preview modes from competing for the same device.
    import tempfile,msvcrt
    lock=open(Path(tempfile.gettempdir())/f'breez-camera-{index}.lock','a+b')
    try:
        msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1)
    except OSError:
        lock.close()
        from tkinter import messagebox
        messagebox.showwarning('Breez','Close the other Breez camera window with Q before starting this one.')
        raise RuntimeError('This camera is already open in Breez')
    print('Opening',name,'with DirectShow',flush=True)
    cap=cv.VideoCapture(index,cv.CAP_DSHOW)
    if not cap.isOpened():
        cap.release()
        lock.close()
        raise RuntimeError(f'Cannot open {name}. Close other camera apps and retry.')
    return LiveFeed(cap,lock)

class Fingers:
    def __init__(self,path):
        import mediapipe as mp
        self.mp=mp
        vision=mp.tasks.vision
        options=vision.HandLandmarkerOptions(
            base_options=mp.tasks.BaseOptions(model_asset_path=str(path)),
            running_mode=vision.RunningMode.VIDEO,num_hands=2)
        self.model=vision.HandLandmarker.create_from_options(options)

    def get(self,frame,t):
        mp=self.mp
        image=mp.Image(image_format=mp.ImageFormat.SRGB,data=cv.cvtColor(frame,cv.COLOR_BGR2RGB))
        hands=self.model.detect_for_video(image,t).hand_landmarks
        h,w=frame.shape[:2]
        return [np.array([(p.x*w,p.y*h) for p in hand]) for hand in hands]

def contact(hands,top,base):
    length=np.linalg.norm(top-base)
    for hand in hands:
        near=np.linalg.norm(hand[[4,8,12,16,20]]-top,axis=1).min()
        if near<.45*length and np.linalg.norm(hand-base,axis=1).min()<.85*length:
            return True
    return False

def initialize(frame,args,window,camera=None):
    if args.markers:return Markers(frame),frame
    if args.boxes:
        top,body=args.boxes[:4],args.boxes[4:]
    else:
        boxes=[]
        try:
            for name in ['1/2   Moving canister top','2/2   Fixed plastic body']:
                box,frame=window.select(frame,name,camera)
                if box is None:return None,frame
                boxes.append(box)
        finally:
            window.canvas.delete('confirmed')
        top,body=boxes
    return Flow(frame,top,body,args.vit),frame

def setup_live(cap,args,window):
    message='Hold the trainer still. Space to start setup   ·   Q quit'
    started=time.monotonic()
    while True:
        ok,frame=cap.read()
        if not ok:raise RuntimeError('Cannot read camera')
        if blank(frame):
            if time.monotonic()-started<2:
                status='Waiting for camera exposure…'
            else:
                status='Black camera feed. Check the shutter, lighting and other camera apps. Q to exit.'
            key=window.show(frame,status)
            if key in ('q','escape'):return None,frame
            continue
        hint='Low light · Add light in front of the trainer.\n' if getattr(cap,'dim',False) is True else ''
        key=window.show(frame,hint+message)
        if key in ('q','escape'):return None,frame
        if key!='space':continue
        try:
            return initialize(frame,args,window,cap)
        except ValueError as exc:
            if args.boxes:raise
            message=f'{exc}\nSpace to retry   ·   Q quit'

def draw(window,frame,obs,hands,cycle,count):
    pt=lambda p:tuple(np.rint(p).astype(int))
    if obs is not None:
        a,b,amount=obs
        cv.line(frame,pt(a),pt(b),(240,220,90),2,cv.LINE_AA)
        for p,c in [(a,(60,60,255)),(b,(255,170,50))]:
            cv.circle(frame,pt(p),7,c,2,cv.LINE_AA)
        state=f'{cycle.phase.upper()}   {amount*100:.1f}%'
    else:state='UNKNOWN   R to reset'
    for hand in hands:
        for j in (4,8,12,16,20):cv.circle(frame,pt(hand[j]),4,(90,235,160),-1)
    cv.rectangle(frame,(0,0),(frame.shape[1],43),(35,26,19),-1)
    cv.putText(frame,f'{state}    Candidates {count}',(12,28),cv.FONT_HERSHEY_SIMPLEX,.62,(218,248,210),1,cv.LINE_AA)
    hint={'ready':'Ready to track movement','compressing':'Movement detected',
          'pressed':'Compression seen. Waiting for release',
          'rearm':'Hold still at rest'}.get(cycle.phase,'')
    if obs is None:hint='Tracking lost. Reset with the trainer at rest'
    return window.show(frame,hint+'   ·   R reset   ·   Q finish')

def run(args):
    live=args.camera is not None
    if args.empty_hand:
        if not live or args.no_hands or args.vit:
            raise ValueError('Use --camera 0 --empty-hand with hand tracking enabled')
        from empty_hand import practice
        return practice(args.camera,args.hand_model,Fingers,camera_source)
    if args.markers and args.vit:raise ValueError('VitTrack requires a body box')
    if args.no_hands and args.require_hand:raise ValueError('Hand evidence requires the hand model')
    if args.sync_error_ms is not None and (live or args.sync_error_ms<0 or
            args.video_start_ms is None or not args.session_id):
        raise ValueError('Sync requires a saved video, session ID, measured offset and nonnegative error')
    if args.video_start_ms is not None and args.video_start_ms<0:raise ValueError('Negative video start')
    if args.out.suffix.lower()!='.json' or (args.video and args.video.resolve()==args.out.resolve()):
        raise ValueError('Choose a separate .json output')
    cycle=Cycle(args.threshold)
    detector=None if args.no_hands else Fingers(args.hand_model)
    cap=camera_source(args.camera) if live else cv.VideoCapture(str(args.video))
    preview=live or args.preview
    events=[]
    counts=dict(frames_submitted=0,hand_results=0,tracking_unknown=0)
    tracker=None
    window=None
    reset=False
    try:
        if preview or not (args.markers or args.boxes):
            from preview import Preview
            window=Preview()
        fps=cap.get(cv.CAP_PROP_FPS)
        if not live and not 0<fps<=500:raise ValueError('Expected constant-frame-rate video')
        if live:
            print('Hold the trainer at rest. Press SPACE to initialize. Q exits.')
            tracker,frame=setup_live(cap,args,window)
            if tracker is None:return
            ok=True
        else:
            ok,frame=cap.read()
            if not ok:raise ValueError('Cannot read video')
            tracker,frame=initialize(frame,args,window)
            if tracker is None:return
        start=time.monotonic_ns()
        last=-1
        while ok:
            if reset:
                tracker,frame=setup_live(cap,args,window) if live else initialize(frame,args,window)
                if tracker is None:break
                cycle.reset()
                reset=False
            i=counts['frames_submitted']
            t=max(last+1,(time.monotonic_ns()-start)//1000000) if live else round(i*1000/fps)
            last=t
            t+=args.video_start_ms or 0
            dark=live and blank(frame)
            hands=detector.get(frame,t) if detector and not dark else []
            obs=None if dark else tracker.update(frame)
            counts['frames_submitted']+=1
            counts['hand_results']+=int(bool(hands))
            counts['tracking_unknown']+=int(obs is None)
            touching=obs is not None and contact(hands,*obs[:2])
            event=cycle.push(t,None if obs is None else obs[2],touching,args.require_hand)
            if event:
                events.append(event)
                print('Visual press candidate at',event['t_ms'],'ms',flush=True)
            if touching:
                events.append(dict(type='hand_near_trainer',t_ms=t,value=True,quality='good'))
            if preview:
                if dark:
                    key=window.show(frame,'Black camera feed. Check the lens and shutter. R reset   ·   Q finish')
                else:
                    key=draw(window,frame,obs,hands,cycle,sum(e['type']=='press_candidate' for e in events))
                if key in ('q','escape'):break
                reset=key=='r'
            ok,frame=cap.read()
        result=dict(schema_version=1,source='vision',session_id=args.session_id or 'local',
                    status='ok',sync_valid=args.sync_error_ms is not None,
                    sync_error_ms=args.sync_error_ms,events=sorted(events,key=lambda e:e['t_ms']),
                    metrics=counts,unavailable=[])
        if counts['tracking_unknown']:
            result['unavailable'].append(dict(type='press_candidate',reason='tracking_lost_some_frames'))
        args.out.parent.mkdir(parents=True,exist_ok=True)
        args.out.write_text(json.dumps(result,indent=2,allow_nan=False))
        print(args.out,counts)
        return result
    finally:
        cap.release()
        if detector:detector.model.close()
        if window:window.close()

def parser():
    p=argparse.ArgumentParser(description=__doc__)
    source=p.add_mutually_exclusive_group(required=True)
    source.add_argument('--camera',type=int)
    source.add_argument('--video',type=Path)
    mode=p.add_mutually_exclusive_group()
    mode.add_argument('--empty-hand',action='store_true',help='Practice a pinch inside the target. No event export.')
    mode.add_argument('--markers',action='store_true')
    mode.add_argument('--boxes',type=int,nargs=8,help='canister x y w h then body x y w h')
    p.add_argument('--vit',action='store_true')
    p.add_argument('--preview',action='store_true')
    p.add_argument('--no-hands',action='store_true')
    p.add_argument('--require-hand',action='store_true')
    p.add_argument('--hand-model',type=Path,default=HERE/'hand_landmarker.task')
    p.add_argument('--threshold',type=float,default=.055)
    p.add_argument('--out',type=Path,default=Path('vision.json'))
    p.add_argument('--session-id')
    p.add_argument('--video-start-ms',type=int)
    p.add_argument('--sync-error-ms',type=int)
    return p

if __name__=='__main__':
    p=parser()
    try:run(p.parse_args())
    except (ValueError,RuntimeError,cv.error) as exc:p.error(str(exc))
