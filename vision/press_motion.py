"""Relative pMDI trainer motion in camera pixels. No raw landmarks are persisted."""
from pathlib import Path
import cv2 as cv
import numpy as np

HERE = Path(__file__).resolve().parent

def center(box):
    x,y,w,h=box
    return np.array([x+w/2,y+h/2],np.float32)

def pair(frame):
    """A single round red dot on the canister and a blue dot on the body."""
    hsv=cv.cvtColor(frame,cv.COLOR_BGR2HSV)
    red=cv.inRange(hsv,(0,115,80),(10,255,255))|cv.inRange(hsv,(170,115,80),(179,255,255))
    blue=cv.inRange(hsv,(97,115,60),(133,255,255))
    found=[]
    for mask in (red,blue):
        dots=[]
        for c in cv.findContours(mask,cv.RETR_EXTERNAL,cv.CHAIN_APPROX_SIMPLE)[0]:
            area=cv.contourArea(c)
            if area<50 or area>mask.size*.025:continue
            (x,y),r=cv.minEnclosingCircle(c)
            if area<.73*np.pi*r*r or min(x,y,mask.shape[1]-x,mask.shape[0]-y)<=r:continue
            m=cv.moments(c)
            dots.append((np.array([m['m10']/area,m['m01']/area]),np.sqrt(area/np.pi)))
        if len(dots)!=1:return None
        found.append(dots[0])
    (top,r),(base,s)=found
    if not .65<r/s<1.55:return None
    return top,base,(r+s)/2

class Markers:
    def __init__(self,frame):
        p=pair(frame)
        if p is None:raise ValueError('Show exactly one red and one blue round dot')
        self.top,self.base,self.radius=p
        self.length=np.linalg.norm(self.top-self.base)
        if self.length<45:raise ValueError('Move closer or increase marker spacing')
        self.last=p

    def update(self,frame):
        p=pair(frame)
        if p is None:return None
        top,base,s=p
        scale=s/self.radius
        if not .7<scale<1.35:return None
        gap=np.linalg.norm(top-base)/scale
        if not .6<gap/self.length<1.15:return None
        old=self.last
        self.last=p
        if max(np.linalg.norm(top-old[0]),np.linalg.norm(base-old[1]))>.5*self.length:return None
        return top,base,1-gap/self.length

class Patch:
    """Short-step LK tracking with a backwards check and first-frame appearance check."""
    def __init__(self,gray,box):
        x,y,w,h=box
        if min(x,y)<0 or min(w,h)<12 or x+w>gray.shape[1] or y+h>gray.shape[0]:
            raise ValueError('Select a visible textured region at least 12 px wide and tall')
        mask=np.zeros_like(gray)
        mask[y:y+h,x:x+w]=255
        self.points=cv.goodFeaturesToTrack(gray,100,.01,3,mask=mask)
        if self.points is None or len(self.points)<5:raise ValueError('Too little texture. Try marker mode.')
        self.original=self.points.copy()
        self.box=box
        self.template=gray[y:y+h,x:x+w].copy()

    def follow(self,prev,gray):
        args=dict(winSize=(13,13),maxLevel=3)
        nxt,status,error=cv.calcOpticalFlowPyrLK(prev,gray,self.points,None,**args)
        back,status2,_=cv.calcOpticalFlowPyrLK(gray,prev,nxt,None,**args)
        good=((status>0)&(status2>0)&(error<23)&(np.linalg.norm(back-self.points,axis=2)<1.5)).ravel()
        if good.sum()<max(4,len(good)*.55):return None
        mat,keep=cv.estimateAffinePartial2D(self.original[good],nxt[good],ransacReprojThreshold=2)
        if mat is None or keep.sum()<max(4,good.sum()*.65):return None
        x,y,w,h=self.box
        affine=mat.copy()
        affine[:,2]+=mat[:,:2]@[x,y]
        current=cv.warpAffine(gray,affine,(w,h),flags=cv.INTER_LINEAR|cv.WARP_INVERSE_MAP)
        if current.std()<3 or cv.matchTemplate(current,self.template,cv.TM_CCOEFF_NORMED)[0,0]<.55:
            return None
        self.points=nxt[good]
        self.original=self.original[good]
        return mat

class Flow:
    def __init__(self,frame,top,body,vit=False):
        self.gray=cv.cvtColor(frame,cv.COLOR_BGR2GRAY)
        self.cap=Patch(self.gray,top)
        self.shell=Patch(self.gray,body)
        self.top,self.base=center(top),center(body)
        self.length=np.linalg.norm(self.base-self.top)
        if self.length<45:raise ValueError('Select two separate regions at least 45 pixels apart')
        self.axis=(self.base-self.top)/self.length
        self.vit=None
        if vit:
            params=cv.TrackerVit_Params()
            params.net=str(HERE/'vittrack.onnx')
            self.vit=cv.TrackerVit.create(params)
            self.vit.init(frame,tuple(body))
        self.lost=False

    def update(self,frame):
        if self.lost:return None
        self.lost=True
        gray=cv.cvtColor(frame,cv.COLOR_BGR2GRAY)
        body=self.shell.follow(self.gray,gray)
        cap=self.cap.follow(self.gray,gray)
        if body is None or cap is None:return None
        top=cap@np.r_[self.top,1.]
        base=body@np.r_[self.base,1.]
        if self.vit is not None:
            ok,box=self.vit.update(frame)
            if not ok or np.linalg.norm(center(box)-base)>.4*self.length:return None
        scale=np.linalg.norm(body[:,0])
        if not .65<scale<1.45 or abs(np.linalg.norm(cap[:,0])/scale-1)>.18:return None
        # Inverse body transform removes common translation, rotation and zoom.
        delta=cv.invertAffineTransform(body)@np.r_[top,1.]-self.top
        axial=delta@self.axis
        if np.linalg.norm(delta-axial*self.axis)>max(3,.04*self.length):return None
        if abs(axial)>.35*self.length:return None
        self.gray=gray
        self.lost=False
        return top,base,axial/self.length

class Cycle:
    """Require stable rest, compression on multiple frames and return to rest."""
    def __init__(self,threshold=.055):
        if not .01<=threshold<=.25:raise ValueError('Threshold must be 0.01 to 0.25')
        self.threshold=threshold
        self.last=None
        self.reset()

    def reset(self):
        self.phase='rearm'
        self.rest=None
        self.start=None
        self.down=None
        self.release=None
        self.samples=0
        self.touch=False

    def push(self,t,amount,touch=None,require_hand=False):
        if self.last is not None and (t<=self.last or t-self.last>200):self.reset()
        self.last=t
        if amount is None or not np.isfinite(amount) or amount<-.05 or amount>.32:
            self.reset()
            return None
        low=self.threshold*.42
        if self.phase=='rearm':
            if abs(amount)>low:self.rest=None
            elif self.rest is None:self.rest=t
            elif t-self.rest>=160:self.phase='ready'
            return None
        if self.phase=='ready':
            if amount<self.threshold:return None
            self.phase='compressing'
            self.start=t
        if t-self.start>2400:
            self.reset()
            return None
        if self.phase=='compressing':
            if amount<low:
                self.reset()
                return None
            if amount>=self.threshold:
                self.samples+=1
                self.touch |= bool(touch)
            if self.samples>=2 and t-self.start>=30:
                self.phase='pressed'
                self.down=t
            return None
        self.touch |= bool(touch)
        if abs(amount)>low:
            self.release=None
        elif self.release is None:
            self.release=t
        elif t-self.release>=30:
            # The association interval describes compression, not the entire hold.
            ok=self.touch or not require_hand
            event=dict(type='press_candidate',start_ms=self.start,end_ms=self.down,
                       t_ms=(self.start+self.down)//2,quality='good')
            self.reset()
            self.rest=t
            return event if ok else None
        return None
