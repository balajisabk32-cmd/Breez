"""Train V5's independent temporal onset and boundary heads, leaving v4 frozen."""
import numpy as np
from train_temporal import Temporal, encode, torch, F, DEVICE, ROOT, records, CAL, read, nn
from temporal import infer

OUT = ROOT/'models/v5'
N = 24000

def fit():
    rng = np.random.default_rng(508)
    torch.manual_seed(508)
    rows = [row for row in records() if row[0][7:17] not in CAL]
    bank = {k:[x[a:b] for _,x,ann in rows for a,b,c in ann if c==k]
            for k in ['Drug','Inhale']}
    bg = read(ROOT/'data/DKITCHEN_ch08.wav')[:1600000].astype('f')
    negatives = [read(p) for p in sorted((ROOT/'data/negative_train').glob('*.wav'))]
    model = Temporal()
    model.head = nn.Conv1d(64,8,1)
    model = model.to(DEVICE)
    opt = torch.optim.AdamW(model.parameters(),lr=.002)
    steps = 2200
    sched = torch.optim.lr_scheduler.OneCycleLR(opt,.003,total_steps=steps,pct_start=.08)
    print(DEVICE,len(rows),len(negatives),flush=True)
    for step in range(steps):
        X = np.zeros((32,N),'f')
        Y = np.zeros((32,8,N//80),'f')
        for i,x in enumerate(X):
            if i<16:
                x[:] = rng.standard_normal(N,dtype='f')*10**rng.uniform(-5.8,-4)
                a = rng.integers(5600,10000)
                p = a+rng.integers(-4800,5600)
                ann = []
                for name,t in [('Inhale',a),('Drug',p)]:
                    if rng.random()<.075:continue
                    clip = bank[name][rng.integers(len(bank[name]))][:N-t]
                    # Vary durations independently so an early breath ending is
                    # not a reliable cue for where a hidden press began.
                    if name=='Inhale' and rng.random()<.75:
                        size = int(len(clip)*rng.uniform(.32,1.))
                        clip = clip[:size].copy()
                        fade = min(size,rng.integers(10,1200))
                        clip[-fade:] *= np.linspace(1,0,fade)
                    gain = 10**rng.uniform(-1.1 if name=='Drug' else -.55,.05)
                    x[t:t+len(clip)] += gain*clip
                    ann.append((t,t+len(clip),name))
            else:
                if i==31:
                    src,labels = negatives[rng.integers(len(negatives))],[]
                else:
                    _,src,labels = rows[rng.integers(len(rows))]
                speed = rng.uniform(.8,1.55) if i%2 else 1.
                j = rng.integers(max(1,len(src)-int(N*speed)+1))
                seg = src[j:j+int(N*speed)]
                if speed!=1:
                    seg = np.interp(np.arange(0,len(seg),speed)[:N],np.arange(len(seg)),seg)
                x[:len(seg)] = seg
                ann = [((a-j)/speed,(b-j)/speed,c) for a,b,c in labels]
            for a,b,c in ann:
                if c not in ('Drug','Inhale','Exhale'):continue
                k = ('Drug','Inhale','Exhale').index(c)
                if a<N and b>0:Y[i,5+k,max(0,round(a/80)):round(b/80)]=1
                for t,h in [(a,k)]+([(b,k+2)] if k else []):
                    if 0<t<N:
                        j = round(t/80)
                        Y[i,h,max(0,j-6):j+7] = 1
            if rng.random()<.28:
                j = rng.integers(len(bg)-N)
                z = bg[j:j+N]
                x += z*(x.std()/(z.std()+1e-8))*10**rng.uniform(-1.6,-.25)
            if rng.random()<.25:
                lag = rng.integers(50,700)
                x[lag:] += x[:-lag]*rng.uniform(-.35,.35)
        signal = torch.as_tensor(X,device=DEVICE)
        target = torch.as_tensor(Y,device=DEVICE)
        encoded = encode(signal)
        # Simulate smooth log-frequency microphone gain changes.
        tilt = F.interpolate(torch.randn(32,1,5,device=DEVICE),size=24,mode='linear')
        encoded[:,24:] += (tilt-tilt.mean(2,True)).transpose(1,2)*.16
        logits = model(encoded)
        loss = F.binary_cross_entropy_with_logits(logits,target,
            pos_weight=torch.tensor([5,5,5,5,5,1,1,1],device=DEVICE)[:,None])
        opt.zero_grad()
        loss.backward()
        opt.step()
        sched.step()
        if step%250==0:print(step,float(loss.detach()),flush=True)
    net = model.export()
    ref = model(encode(signal[:1])).sigmoid()[0].detach().cpu().numpy()
    error = np.max(abs(ref-infer(X[0],net)))
    print('export error',error,flush=True)
    assert error<.01
    OUT.mkdir(exist_ok=True)
    np.savez(OUT/'events_aug.npz',**net)

if __name__=='__main__':fit()
