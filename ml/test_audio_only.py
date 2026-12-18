import unittest
import numpy as np
import json
from jsonschema import Draft202012Validator
from acoustics import ROOT,DEV,TEST
from audio_only import measure,spans,analyze,load_models,hiss_segments
from refine import microphone

class Tests(unittest.TestCase):
    def test_versions(self):
        # Keep the public test suite runnable without downloading RDA.
        x=np.random.default_rng(17).normal(0,.001,16000)
        x[4000:12000]*=20
        validator=Draft202012Validator(json.loads((ROOT/'audio.schema.json').read_text()))
        for version in ['v3','v4','v6','watch']:
            result=analyze(x,load_models(version=version))
            validator.validate(result)
            if version=='watch':
                self.assertFalse(result['press_intervals_ms'])
                self.assertEqual(result['confidence_kind'],'frame_score')
            if version=='v4':
                for e in result['events']:
                    if e['type']=='actuation':self.assertEqual(e['conf'],e['frame_score'])

    def test_temporal_grid(self):
        from temporal import load_net,infer
        net=load_net()
        for length in (4000,4001,12345):
            score=infer(np.zeros(length),net)
            self.assertEqual(score.shape,(3,(length+79)//80))
            self.assertTrue(np.all((score>=0)&(score<=1)))

    def test_contract(self):
        schema=json.loads((ROOT/'audio.schema.json').read_text())
        Draft202012Validator.check_schema(schema)
        validator=Draft202012Validator(schema)
        validator.validate(analyze(np.zeros(4001),load_models()))
        for day in (DEV,TEST):
            for r in json.loads((ROOT/'reports'/('audio-'+day+'.json')).read_text()).values():
                validator.validate(r)
                times=[e['t_ms'] for e in r['events']]
                self.assertEqual(times,sorted(times))
                self.assertTrue(all(t<=r['duration_ms'] for t in times))
                self.assertTrue(all(a<b<=r['duration_ms'] for a,b in r['press_intervals_ms']))
                for row in r['inhales']:
                    if row['duration_ms'] is not None:
                        self.assertEqual(row['end_ms']-row['start_ms'],row['duration_ms'])
    def test_short(self):
        with self.assertRaises(ValueError):
            analyze(np.ones(3999),{})
    def test_frication(self):
        high=np.ones(20)
        self.assertEqual(hiss_segments(high,high,high>0),[(0,20)])
        self.assertFalse(hiss_segments(high,high,high<0))
        self.assertFalse(hiss_segments(high,high,np.arange(20)<3))
    def test_mic_alignment(self):
        x=np.zeros(8000);x[2345]=1
        y=microphone(x,np.random.default_rng(3))
        self.assertEqual(len(y),len(x))
        self.assertEqual(abs(y).argmax(),2345)
    def test_two_breaths_one_press(self):
        rows=measure([(100,150,.91)],[(10,90,.85),(130,200,.82)],np.zeros(301,bool))
        self.assertTrue(all(r['coordination']=='ambiguous' for r in rows))
    def test_boundaries(self):
        self.assertEqual(spans(np.array([1,1,0,1,1,0,0,1]),1,2),[(0,5)])
    def test_overlap_and_quiet(self):
        r=measure([(120,160,.9)],[(100,250,.8)],np.ones(400,bool))[0]
        self.assertEqual((r['duration_ms'],r['press_delta_ms'],r['overlap_ms']),(1500,200,400))
        self.assertEqual(r['post_quiet_ms'],1500)
        self.assertTrue(r['quiet_truncated'])
    def test_ambiguous(self):
        for presses in [[(40,50,.8),(100,120,.9)],[(80,100,.15)],[]]:
            self.assertIsNone(measure(presses,[(90,200,.9)],np.ones(500,bool))[0]['press_delta_ms'])
    def test_signed_and_truncated(self):
        q=np.ones(500,bool)
        r=measure([(50,75,.9)],[(100,250,.8)],q)[0]
        self.assertEqual(r['press_delta_ms'],-500)
        self.assertEqual(r['coordination'],'press_first')
        self.assertIsNone(measure([],[(300,500,.8)],q)[0]['duration_ms'])
    def test_silence_and_clipping(self):
        clf=load_models()
        for x in [np.zeros(16000),np.tile([-1.,1.],8000)]:
            result=analyze(x,clf)
            self.assertFalse(result['events'])
            self.assertTrue(result['unscored'])
    def test_quiet_requires_observation(self):
        self.assertIsNone(measure([],[(20,100,.8)],np.zeros(500,bool))[0]['post_quiet_ms'])

if __name__=='__main__': unittest.main()
