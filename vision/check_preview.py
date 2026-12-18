"""End-to-end Tk setup regression using generated frames and simulated input."""
from press import parser,setup_live
from preview import Preview
from test_press import fixture

class Camera:
    n=0
    def read(self):
        self.n+=1
        image=fixture()
        image[0,0]=self.n%255
        return True,image

def check():
    cam=Camera()
    window=Preview()
    window.root.attributes('-alpha',0)
    args=parser().parse_args(['--camera','0','--no-hands'])
    def drag(x,y,w,h):
        for action,a,b in [('<ButtonPress-1>',x,y),('<B1-Motion>',x+w,y+h),('<ButtonRelease-1>',x+w,y+h)]:
            window.canvas.event_generate(action,x=a,y=b)
    def step():
        label=window.message.cget('text')
        if 'Space to start' in label:window.set_key('space')
        elif '1/2' in label:
            if window.box is None:drag(130,45,4,4)
            elif 'Too small' in label:drag(130,45,60,42)
            elif 'Enter to confirm' in label:window.set_key('return')
        elif '2/2' in label:
            if window.box is None:drag(120,126,80,100)
            elif 'Enter to confirm' in label:window.set_key('return')
        window.root.after(40,step)
    window.root.after(80,step)
    window.root.after(5000,lambda:window.set_key('q'))
    try:
        tracker,frame=setup_live(cam,args,window)
        assert tracker is not None and cam.n>=6 and frame[0,0,0]==cam.n%255
        assert tracker.update(frame) is not None
        assert not window.canvas.find_withtag('confirmed')
        print('Live setup passed with',cam.n,'generated frames')
    finally:window.close()

if __name__=='__main__':check()
