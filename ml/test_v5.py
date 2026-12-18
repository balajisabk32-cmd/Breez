import unittest
import json
import tempfile
from pathlib import Path
from scipy.io import wavfile
from phone_eval import sessions
import numpy as np
from jsonschema import Draft202012Validator
from acoustics import ROOT
from audio_only import load_models, analyze
from experimental_v5 import boundary, predict
from fuse_v5 import fuse

class Fusion(unittest.TestCase):
    def setUp(self):
        self.audio=dict(time_origin='wav_start',events=[dict(type='actuation',t_ms=900)])
        self.vision=dict(session_id='x',source='vision',sync_valid=True,sync_error_ms=20,status='ok',
            events=[dict(type='press_candidate',start_ms=990,end_ms=1050,t_ms=1020,quality='good')])
    def result(self):
        return fuse(self.audio,self.vision,'x',100)
    def test_unique(self):
        self.vision['events'] += [dict(type='head_pitch',t_ms=990+i*20,value=i,unit='deg',quality='good') for i in range(3)]
        self.vision['events'].append(dict(type='hand_near_trainer',t_ms=980,value=True,quality='good'))
        match=self.result()['associations'][0]
        self.assertEqual(match['head_pitch_deg'],1)
        self.assertEqual(match['audio_session_ms'],1000)
        self.assertTrue(match['hand_near_trainer'])
        self.assertEqual(self.audio['events'][0]['t_ms'],900)
    def test_no_camera(self):
        self.assertEqual(fuse(self.audio,None,'x',100)['status'],'audio_only')
    def test_unaligned(self):
        self.assertEqual(fuse(self.audio,self.vision,'y',100)['status'],'unaligned')
        self.vision['sync_valid']=False
        self.assertEqual(self.result()['associations'],[])
    def test_ambiguous(self):
        self.vision['events']*=2
        self.assertEqual(self.result()['status'],'ambiguous')
        self.assertEqual(self.result()['associations'],[])
    def test_no_audio(self):
        self.audio['events']=[]
        self.assertEqual(self.result()['associations'],[])
    def test_conflict(self):
        self.vision['events'].append(dict(type='hand_near_trainer',t_ms=1000,value=False,quality='good'))
        self.assertEqual(self.result()['status'],'ambiguous')

class Experimental(unittest.TestCase):
    def test_phone_manifest(self):
        with tempfile.TemporaryDirectory() as d:
            manifest=Path(d)/'sessions.json'
            wavfile.write(Path(d)/'fixture.wav',16000,np.zeros(16000,dtype=np.int16))
            item=dict(device='simulated',wav='fixture.wav',distance_cm=15,annotation_complete=True,
                      events=[{'class':'Exhale','start_ms':120,'end_ms':980}])
            manifest.write_text(json.dumps([item]))
            self.assertEqual(list(sessions(manifest))[0][1][2],[(960,7840,'Exhale')])
            manifest.write_text(json.dumps([item,item]))
            with self.assertRaises(ValueError):list(sessions(manifest))
    def test_frozen_v4(self):
        self.assertNotIn('v5',load_models(version='v4'))
    def test_boundaries(self):
        self.assertEqual(boundary(np.zeros(100),45,25,30),45)
        self.assertEqual(boundary(np.ones(100),100,25,30),100)
    def test_inference(self):
        model=load_models(version='v5')
        schema=Draft202012Validator(json.loads((ROOT/'audio.schema.json').read_text()))
        for n in (4001,24000,24001,36107):
            x=np.zeros(n)
            self.assertEqual(predict(x,model['v5'][0]).shape,(8,(n+79)//80))
            out=analyze(x,model)
            schema.validate(out)
            self.assertFalse(out['events'])
            self.assertEqual(out['confidence_kind'],'frame_score')

if __name__=='__main__':unittest.main()
