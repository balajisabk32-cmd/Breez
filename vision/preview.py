"""Tk video preview and region selection. Works with headless OpenCV wheels."""
import tkinter as tk
import cv2 as cv

class Preview:
    def __init__(self):
        self.root=tk.Tk()
        self.root.title('Breez   /   Press tracking')
        self.root.configure(bg='#101d29')
        self.message=tk.Label(self.root,bg='#101d29',fg='#c4f5e3',padx=16,pady=12,
                              font=('Segoe UI',11,'bold'),anchor='w')
        self.message.pack(fill='x')
        self.canvas=tk.Canvas(self.root,highlightthickness=0,bg='#101d29')
        self.canvas.pack()
        self.image_id=self.canvas.create_image(0,0,anchor='nw')
        self.selecting=False
        self.key=None
        self.box=None
        self.drag=None
        self.root.bind('<KeyPress>',self.on_key)
        self.root.protocol('WM_DELETE_WINDOW',lambda:self.set_key('q'))
        self.canvas.bind('<ButtonPress-1>',self.begin)
        self.canvas.bind('<B1-Motion>',self.move)
        self.canvas.bind('<ButtonRelease-1>',self.move)
        self.canvas.focus_set()

    def set_key(self,k):
        self.key=k

    def on_key(self,e):
        self.set_key(e.keysym.lower())

    def begin(self,e):
        if not self.selecting:return
        self.canvas.delete('box')
        self.box=None
        self.drag=(e.x,e.y)

    def move(self,e):
        if self.drag is None:return
        x,y=self.drag
        x2=max(0,min(e.x,self.width))
        y2=max(0,min(e.y,self.height))
        self.canvas.delete('box')
        self.canvas.create_rectangle(x,y,x2,y2,outline='#61ffc1',width=2,tags='box')
        self.box=tuple(round(v/self.scale) for v in (min(x,x2),min(y,y2),abs(x-x2),abs(y-y2)))

    def show(self,frame,message):
        h,w=frame.shape[:2]
        self.scale=min(1,(self.root.winfo_screenwidth()-100)/w,(self.root.winfo_screenheight()-180)/h)
        self.width,self.height=int(w*self.scale),int(h*self.scale)
        display=cv.resize(frame,(self.width,self.height)) if self.scale<1 else frame
        self.img=tk.PhotoImage(data=cv.imencode('.ppm',display)[1].tobytes(),format='PPM')
        self.canvas.configure(width=self.width,height=self.height)
        self.canvas.itemconfigure(self.image_id,image=self.img)
        self.message.configure(text=message,wraplength=max(300,self.width-24),justify='left')
        self.root.update()
        k,self.key=self.key,None
        return k

    def select(self,frame,name,camera=None):
        self.drag=self.box=None
        self.selecting=True
        mode='LIVE · Hold still' if camera is not None else 'VIDEO PAUSED'
        try:
            while True:
                if camera is not None:
                    ok,frame=camera.read()
                    if not ok:raise RuntimeError('Lost camera during setup')
                valid=self.box and min(self.box[2:])>=12
                hint='Enter to confirm or drag again' if valid else (
                    'Too small. Drag a larger box' if self.box else 'Drag a box with the mouse')
                k=self.show(frame,f'{mode}   |   {name}\n{hint}    ·    R restart    ·    Q quit')
                if k in ('q','escape'):return None,frame
                if k=='r':raise ValueError('Setup restarted')
                if k in ('return','kp_enter') and self.box and min(self.box[2:])>=12:
                    self.canvas.itemconfigure('box',outline='#ffcc66',tags='confirmed')
                    return self.box,frame
                if camera is None:self.root.after(25)
        finally:
            self.selecting=False
            self.drag=None
            self.canvas.delete('box')

    def close(self):
        self.root.destroy()
