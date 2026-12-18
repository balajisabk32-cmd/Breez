"""Generated geometry only. No patient footage or camera required."""
import tempfile
import unittest
from press import *
from press_motion import pair
from empty_hand import Pinch, target, overlay, in_box

class EmptyHand(unittest.TestCase):
    def setUp(self):
        self.frame=np.zeros((480,640,3),np.uint8)
        self.box=target(self.frame)
        self.pinch=Pinch()

    def step(self,t,gap,x=320):
        h=np.tile([x,300],(21,1))
        h[9]=[x,200]
        h[4]=[x,240]
        h[8]=[x,240-gap]
        return self.pinch.update(t,[h],self.box)

    def test_feedback(self):
        self.assertEqual(overlay(self.frame,[],self.box,False),'Detecting')
        self.assertFalse(self.step(0,80))
        self.assertFalse(self.step(100,80))
        self.assertFalse(self.step(200,15))
        self.assertTrue(self.step(300,15))
        self.assertEqual(overlay(self.frame,[],self.box,True),'Pressed correctly')
        self.assertFalse(self.step(1750,15))

    def test_whole_box(self):
        lo,hi=self.box
        for center in np.linspace(lo,hi,5):
            for y in np.linspace(lo[1],hi[1],5):
                pinch=Pinch()
                x=center[0]
                h=np.tile([x,y+70],(21,1))
                h[9]=[x,y-30]
                for t,gap in [(0,35),(50,8),(100,8)]:
                    h[4]=[x,y+gap]
                    h[8]=[x,y-gap]
                    self.assertTrue(in_box(h,self.box))
                    pressed=pinch.update(t,[h],self.box)
                    overlay(self.frame,[h],self.box,pressed,pinch.armed)
                self.assertEqual(pinch.count,1)
        for pt in (lo-[1,0],hi+[0,1]):
            self.assertFalse(in_box(np.tile(pt,(21,1)),self.box))

    def test_no_false_press(self):
        for t in range(0,500,100):self.assertFalse(self.step(t,10))
        for t in range(500,1000,100):self.assertFalse(self.step(t,80 if t<800 else 10,50))
        self.step(1100,80)
        self.step(1200,80)
        self.pinch.update(1300,[],self.box)
        self.assertFalse(self.step(1400,10))
        self.assertFalse(self.step(1500,10))

    def test_repeat_without_pause(self):
        for i in range(10):
            t=i*150
            self.assertFalse(self.step(t,46))
            self.assertFalse(self.step(t+50,15))
            self.assertTrue(self.step(t+100,15))
            self.assertEqual(self.pinch.count,i+1)

    def test_held_pinch_counts_once(self):
        self.step(0,60)
        for t in range(50,2500,50):self.step(t,12)
        self.assertEqual(self.pinch.count,1)
        self.assertFalse(self.step(2500,160))
        self.step(2550,10)
        self.assertTrue(self.step(2600,10))
        self.assertEqual(self.pinch.count,2)

BOXES=[130,45,60,42,120,126,80,100]

def fixture(dy=0,shift=0,angle=0,zoom=1,occlude=False):
    frame=np.full((288,384,3),40,np.uint8)
    for x,y,w,h in [(130,45+dy,60,42),(120,126,80,100)]:
        cv.rectangle(frame,(x,y),(x+w,y+h),(180,180,180),-1)
        for j in range(6,h,13):
            for i in range(5,w,12):
                cv.circle(frame,(x+i,y+j),3,(65,65,65),-1)
    cv.circle(frame,(160,66+dy),10,(0,0,255),-1)
    cv.circle(frame,(160,176),10,(255,0,0),-1)
    if occlude:frame[:105,:,:]=40
    mat=cv.getRotationMatrix2D((160,176),angle,zoom)
    mat[:,2]+=[shift,shift]
    return cv.warpAffine(frame,mat,(384,288))

def sample(path):
    writer=cv.VideoWriter(str(path),cv.VideoWriter_fourcc(*'MJPG'),25,(384,288))
    assert writer.isOpened()
    for i in range(48):
        dy=10 if 12<=i<19 or 32<=i<38 else 0
        writer.write(fixture(dy,round(6*np.sin(i/4))))
    writer.release()

class Tests(unittest.TestCase):
    def test_low_light(self):
        from unittest.mock import Mock
        camera=Mock()
        sample=fixture()
        dark=np.clip(sample.astype(float)*.06,0,255).astype(np.uint8)
        camera.read.side_effect=[(True,dark),(True,sample),(True,np.zeros_like(sample))]
        feed=LiveFeed(camera)
        ok,corrected=feed.read()
        self.assertTrue(ok and feed.dim)
        self.assertGreater(corrected.mean(),dark.mean()*4)
        np.testing.assert_array_equal(feed.read()[1],sample)
        self.assertTrue(blank(feed.read()[1]))

    def test_blank_feed(self):
        frame=np.zeros((480,640,3),np.uint8)
        frame[20:22,20:22]=255
        self.assertTrue(blank(frame))
        self.assertFalse(blank(fixture()))

    def test_black_camera_recovers(self):
        from unittest.mock import Mock
        cap=Mock()
        cap.read.side_effect=[(True,np.zeros_like(fixture())),(True,fixture())]
        window=Mock()
        window.show.return_value='space'
        args=parser().parse_args(['--camera','0','--markers'])
        tracker,frame=setup_live(cap,args,window)
        self.assertEqual(cap.read.call_count,2)
        self.assertIsNotNone(tracker.update(frame))

    def test_video(self):
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/'press.avi'
            sample(path)
            for mode in [['--markers'],['--boxes',*map(str,BOXES)]]:
                result=run(parser().parse_args(['--video',str(path),'--out',str(path.with_suffix('.json')),
                                               '--no-hands',*mode]))
                self.assertFalse(result['sync_valid'])
                self.assertEqual([e['start_ms'] for e in result['events']],[480,1280])

    def test_rigid(self):
        for tracker in [Markers(fixture()),Flow(fixture(),BOXES[:4],BOXES[4:])]:
            for i in range(16):
                obs=tracker.update(fixture(0,i,i*.8,1+i*.004))
                self.assertIsNotNone(obs)
                self.assertLess(abs(obs[2]),.045)

    def test_occlusion(self):
        for tracker in [Markers(fixture()),Flow(fixture(),BOXES[:4],BOXES[4:])]:
            self.assertIsNone(tracker.update(fixture(occlude=True)))

    def test_lateral(self):
        f=fixture()
        f[:100]=np.roll(f[:100],9,axis=1)
        self.assertIsNone(Flow(fixture(),BOXES[:4],BOXES[4:]).update(f))

    def test_ambiguous(self):
        f=fixture()
        cv.circle(f,(50,60),10,(0,0,255),-1)
        self.assertIsNone(pair(f))

    def test_cycles(self):
        def simulate(data,touch=False,required=False):
            cycle=Cycle()
            return [e for i,v in enumerate([0]*8+data) if (e:=cycle.push(40*i,v,touch,required))]
        self.assertFalse(simulate([.1]+[0]*6))
        self.assertFalse(simulate([.1]*8))
        self.assertFalse(simulate([.1]*3+[None]+[0]*6))
        self.assertFalse(simulate([.1]*75+[0]*6))
        self.assertFalse(simulate([.1]*5+[0]*6,False,True))
        self.assertEqual(len(simulate([.1]*5+[0]*6,True,True)),1)

    def test_contact(self):
        top,base=np.array([100,80]),np.array([100,180])
        hand=np.zeros((21,2))
        self.assertFalse(contact([hand],top,base))
        hand[8]=top
        hand[4]=base
        self.assertTrue(contact([hand],top,base))

    def test_gap(self):
        cycle=Cycle()
        for t in range(0,400,40):cycle.push(t,0)
        cycle.push(400,.1)
        cycle.push(440,.1)
        cycle.push(800,0)
        self.assertIsNone(cycle.push(850,0))
        self.assertEqual(cycle.phase,'rearm')

if __name__=='__main__':unittest.main()
