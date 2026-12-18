"""Specialist for press onset under a concurrent breath, trained on RDA mixtures."""
import numpy as np
from train_temporal import Temporal, encode, torch, F, DEVICE, DIR, records, CAL

def fit():
    rng = np.random.default_rng(942)
    torch.manual_seed(942)
    rows = [r for r in records() if r[0][7:17] not in CAL]
    bank = {k:[x[a:b] for _,x,ann in rows for a,b,c in ann if c==k] for k in ('Drug','Inhale')}
    model = Temporal().to(DEVICE)
    opt = torch.optim.AdamW(model.parameters(),lr=.002)
    steps = 800
    sched = torch.optim.lr_scheduler.OneCycleLR(opt,.003,total_steps=steps,pct_start=.1)
    for step in range(steps):
        X = rng.standard_normal((32,16000),dtype='f')*10**rng.uniform(-5.6,-4)
        Y = np.zeros((32,3,200),'f')
        for i,x in enumerate(X):
            a = rng.integers(4000,9000)
            t = a+rng.integers(-3600,5000)
            for k,start in [('Inhale',a),('Drug',t)]:
                if rng.random()<.08:continue
                clip = bank[k][rng.integers(len(bank[k]))][:len(x)-start]
                x[start:start+len(clip)] += clip*10**rng.uniform(-1,.1)
                j = round(start/80)
                Y[i,int(k=='Inhale'),max(0,j-4):j+5] = 1
                if k=='Drug':Y[i,2,j:round((start+len(clip))/80)] = 1
            if i%3==0:
                lag = rng.integers(50,500)
                x[lag:] += x[:-lag]*rng.uniform(-.25,.25)
        logits = model(encode(torch.as_tensor(X,device=DEVICE)))
        loss = F.binary_cross_entropy_with_logits(logits,torch.as_tensor(Y,device=DEVICE))
        opt.zero_grad()
        loss.backward()
        opt.step()
        sched.step()
        if step%200==0:print(step,float(loss.detach()),flush=True)
    np.savez(DIR/'overlap.npz',**model.export())

if __name__=='__main__':fit()
