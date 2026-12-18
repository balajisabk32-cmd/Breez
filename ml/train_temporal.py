"""Train per-device temporal models and export CPU weights."""
import numpy as np
from acoustics import records, read, CLASSES, ROOT
from refine import CAL, microphone
from external_test import watch
from temporal import DIR, MEL, DILATIONS, infer
import torch
from torch import nn
from torch.nn import functional as F

N = 32000
DEVICE = 'cuda' if torch.cuda.is_available() else 'cpu'

class Temporal(nn.Module):
    def __init__(self):
        super().__init__()
        self.layers = nn.ModuleList(nn.Sequential(
            nn.Conv1d(48 if not i else 64,64,5,dilation=d,padding=2*d),
            nn.BatchNorm1d(64), nn.SiLU(), nn.Dropout1d(.1))
            for i,d in enumerate(DILATIONS))
        self.head = nn.Conv1d(64,3,1)

    def forward(self,z):
        for i,layer in enumerate(self.layers):
            z = layer(z) + (z if i else 0)
        return self.head(z)

    def export(self):
        self.eval()
        result = dict(head=self.head.weight[:,:,0].T,bias=self.head.bias)
        for i,layer in enumerate(self.layers):
            conv = nn.utils.fuse_conv_bn_eval(layer[0],layer[1])
            result[f'w{i}'] = conv.weight.permute(2,1,0)
            result[f'b{i}'] = conv.bias
        return {k:v.detach().cpu().numpy() for k,v in result.items()}

def encode(x):
    frames = F.pad(x,(100,99)).unfold(1,200,80)
    spec = torch.fft.rfft(frames*torch.hann_window(200,periodic=False,device=DEVICE),256)
    z = (spec.abs().square() @ torch.as_tensor(MEL,device=DEVICE)+1e-10).log()
    return torch.cat([(z-z.mean(1,True))/5,(z-z.mean(2,True))/5],2).transpose(1,2)

def train(domain):
    torch.manual_seed(825)
    rng = np.random.default_rng(825)
    is_watch = domain=='watch'
    if is_watch:
        rows = [r for r in watch() if int(r[0].split('/s')[1].split('_')[0])<=5]
    else:
        rows = [r for r in records() if r[0][7:17] not in CAL]
        rows.extend((p.name,read(p),[]) for p in sorted((ROOT/'data/negative_train').glob('*.wav')))
    bank = {k:[x[a:b] for _,x,ann in rows for a,b,c in ann if c==k] for k in CLASSES}
    noise = read(ROOT/'data/DKITCHEN_ch08.wav')[:1600000].astype('f')
    model = Temporal().to(DEVICE)
    opt = torch.optim.AdamW(model.parameters(),lr=.002)
    steps = 600 if is_watch else 1600
    sched = torch.optim.lr_scheduler.OneCycleLR(opt,.0025,total_steps=steps,pct_start=.1)
    batch = 32
    print(DEVICE,domain,len(rows),flush=True)
    for step in range(steps):
        X = np.zeros((batch,N),'f')
        Y = np.zeros((batch,3,N//80),'f')
        for i,x in enumerate(X):
            if not is_watch and i<8:
                x[:] = rng.standard_normal(N,dtype='f')*10**rng.uniform(-6,-4)
                a = rng.integers(5600,12400)
                b = a + rng.choice([0,rng.integers(-4800,6000)])
                ann = []
                for k,t in [('Inhale' if i<6 else 'Exhale',a),('Drug',b)]:
                    if rng.random()<.08: continue
                    clip = bank[k][rng.integers(len(bank[k]))][:N-t]
                    x[t:t+len(clip)] += clip*10**rng.uniform(-1,.15)
                    ann.append((t,t+len(clip),k))
            else:
                _,src,labels = rows[rng.integers(len(rows))]
                start = rng.integers(min(0,len(src)-N),max(0,len(src)-N)+1)
                seg = src[max(0,start):start+N]
                x[max(0,-start):max(0,-start)+len(seg)] = seg
                ann = [(a-start,b-start,c) for a,b,c in labels]
            for a,b,c in ann:
                if c in CLASSES and b>0 and a<N:
                    Y[i,CLASSES.index(c),max(0,(a+79)//80):(b+79)//80] = 1
            if rng.random()<.4:
                j = rng.integers(len(noise)-N)
                bg = noise[j:j+N]
                x += bg*x.std()/(bg.std()+1e-9)*10**rng.uniform(-1.6,-.3)
                lag = rng.integers(60,750)
                x[lag:] += x[:-lag]*rng.uniform(-.35,.35)
                if i%4==0: x[:] = microphone(x,rng)
                if i%3==0:
                    x[:] = np.tanh(x/(x.std()*rng.uniform(3,12)+1e-8))*.1
        signal = torch.as_tensor(X,device=DEVICE)
        target = torch.as_tensor(Y,device=DEVICE)
        logits = model(encode(signal))
        loss = F.binary_cross_entropy_with_logits(logits,target)
        opt.zero_grad()
        loss.backward()
        opt.step()
        sched.step()
        if step%200==0: print(step,float(loss.detach()),flush=True)
    net = model.export()
    reference = model(encode(signal[:1])).sigmoid()[0].detach().cpu().numpy()
    print('export error',np.max(abs(reference-infer(X[0],net))),flush=True)
    DIR.mkdir(exist_ok=True)
    np.savez(DIR/(domain+'.npz'),**net)

if __name__=='__main__':
    train('rda')
    train('watch')
