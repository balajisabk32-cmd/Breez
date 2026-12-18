"""Gesture practice only. Never report a simulated pinch as an inhaler event."""
import time
import cv2 as cv
import numpy as np


def target(frame):
    h,w=frame.shape[:2]
    r=round(.29*min(w,h))
    return np.array([w//2-r,h//2-r]),np.array([w//2+r,h//2+r])


class Pinch:
    def __init__(self):
        self.count=0
        self.reset()

    def reset(self):
        self.until=-1
        self.armed=False
        self.closed=None
        self.wrist=None
        self.last=None

    def update(self,t,hands,box):
        low,high=box
        matches=[]
        for hand in hands:
            palm=max(np.linalg.norm(hand[0]-hand[9]),np.linalg.norm(hand[5]-hand[17]))
            # The pinch location is the midpoint, including at the box edges.
            if palm>=.10*(high[0]-low[0]) and in_box(hand,box):
                matches.append((hand,palm))
        if len(matches)!=1:
            self.reset()
        else:
            hand,palm=matches[0]
            if self.last is not None and (t-self.last>350 or np.linalg.norm(hand[0]-self.wrist)>palm):
                self.reset()
            self.wrist=hand[0].copy()
            self.last=t
            ratio=np.linalg.norm(hand[4]-hand[8])/palm
            if ratio>=.43:
                self.until=-1
                self.closed=None
                self.armed=True
            elif self.armed and ratio<=.28:
                if self.closed is None:self.closed=t
                if t-self.closed>=30:
                    self.count+=1
                    self.until=t+850
                    self.armed=False
                    self.closed=None
            else:
                self.closed=None
        return t<self.until


INDEX=(255,210,75)
THUMB=(65,180,255)
GREEN=(116,243,105)
INK=(36,26,17)

def in_box(hand,box):
    low,high=box
    point=hand[[4,8]].mean(axis=0)
    return bool(np.all((point>=low)&(point<=high)))


def caption(frame,text,xy,size,color):
    font=cv.FONT_HERSHEY_SIMPLEX
    (w,h),_=cv.getTextSize(text,font,size,1)
    x,y=int(xy[0]),int(xy[1])
    cv.rectangle(frame,(x-w//2-9,y-h//2-7),(x+w//2+9,y+h//2+7),INK,-1)
    cv.putText(frame,text,(x-w//2,y+h//2),font,size,color,1,cv.LINE_AA)

def guidance_overlay(frame,hands,box,pressed,armed):
    lo,hi=box
    label=((lo[0]+hi[0])//2,lo[1]-22)
    size=max(.36,min(.65,(hi[0]-lo[0])/540))
    active=[h for h in hands if in_box(h,box)]
    if pressed:
        caption(frame,'Release',label,size,GREEN)
    elif len(active)!=1:
        caption(frame,'Pinch anywhere in the box',label,size,INDEX)
    elif not armed:
        caption(frame,'Open thumb and index',label,size,THUMB)
    else:
        caption(frame,'Pinch',label,size,GREEN)
        tips=active[0][[4,8]]
        mid=tips.mean(axis=0)
        for tip in tips:
            d=np.linalg.norm(tip-mid)
            if d<22:continue
            unit=(tip-mid)/d
            start=tuple(np.rint(tip-10*unit).astype(int))
            end=tuple(np.rint(mid+5*unit).astype(int))
            for color,width in [(INK,5),(GREEN,2)]:
                cv.arrowedLine(frame,start,end,color,width,cv.LINE_AA,tipLength=.35)


def overlay(frame,hands,box,pressed,armed=False):
    lo,hi=box
    color=(104,235,90) if pressed else (255,203,48)
    cv.rectangle(frame,tuple(lo),tuple(hi),color,2,cv.LINE_AA)
    for x,sx in ((lo[0],1),(hi[0],-1)):
        for y,sy in ((lo[1],1),(hi[1],-1)):
            cv.line(frame,(x,y),(x+sx*25,y),color,5,cv.LINE_AA)
            cv.line(frame,(x,y),(x,y+sy*25),color,5,cv.LINE_AA)
    guidance_overlay(frame,hands,box,pressed,armed)
    for hand in hands:
        for tip,shade in zip(hand[[4,8]],(THUMB,INDEX)):
            point=tuple(np.rint(tip).astype(int))
            cv.circle(frame,point,8,(20,30,30),-1,cv.LINE_AA)
            cv.circle(frame,point,6,GREEN if pressed else shade,-1,cv.LINE_AA)
    return 'Pressed correctly' if pressed else 'Detecting'


def practice(index,model_path,detector_factory,capture_factory):
    from preview import Preview
    gesture=Pinch()
    detector=detector_factory(model_path)
    cap=window=None
    try:
        cap=capture_factory(index)
        window=Preview()
        window.root.title('Breez | Empty-hand practice')
        window.message.configure(anchor='center',font=('Segoe UI',16,'bold'))
        start=time.monotonic_ns()
        last=-1
        while True:
            ok,frame=cap.read()
            if not ok:raise RuntimeError('Camera unavailable. Close other previews and retry.')
            frame=cv.flip(frame,1)
            t=max(last+1,(time.monotonic_ns()-start)//1000000)
            last=t
            if getattr(cap,'gain',1) is None:
                gesture=Pinch()
                window.message.configure(fg='#ffcc66')
                if window.show(frame,'Camera is dark. Check the shutter and lighting.') in ('q','escape'):break
                continue
            hands=detector.get(frame,t)
            box=target(frame)
            pressed=gesture.update(t,hands,box)
            text=overlay(frame,hands,box,pressed,gesture.armed)
            window.message.configure(fg='#81f599' if pressed else '#7bdcff')
            if window.show(frame,text) in ('q','escape'):break
    finally:
        if cap is not None:cap.release()
        if window is not None:window.close()
        detector.model.close()
