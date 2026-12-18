"""Multi-label temporal CNN. Deployment uses NumPy and fused batch normalization."""
import numpy as np
from scipy.special import expit
from threadpoolctl import threadpool_limits
from acoustics import ROOT

DIR = ROOT/'models/v4'
DILATIONS = (1, 2, 4, 8, 16, 32, 1)
hz = 700*(np.exp(np.linspace(0, np.log1p(4000/700), 26))-1)
f = np.arange(129)[:, None]*8000/256
ramp = (f-hz[:-1])/np.diff(hz)
MEL = np.maximum(0, np.minimum(ramp[:, :-1], 1-ramp[:, 1:])).astype('f')

def load_net(name='rda'):
    with np.load(DIR/(name+'.npz')) as data:
        return dict(data)

@threadpool_limits.wrap(limits=1, user_api='blas')
def infer(x, net):
    frames = np.lib.stride_tricks.sliding_window_view(np.pad(x,(100,99)),200)[::80]
    power = abs(np.fft.rfft(frames*np.hanning(200),256))**2
    z = np.log(power @ MEL + 1e-10).astype('f')
    z = np.column_stack(((z-z.mean(0))/5, (z-z.mean(1,keepdims=True))/5))
    for i,d in enumerate(DILATIONS):
        pad = np.pad(z,((2*d,2*d),(0,0)))
        out = sum(pad[k*d:k*d+len(z)] @ net[f'w{i}'][k] for k in range(5))
        out += net[f'b{i}']
        z = out*expit(out) + (z if i else 0)
    return expit(z @ net['head'] + net['bias']).T
