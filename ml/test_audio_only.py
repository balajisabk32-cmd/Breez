import unittest
import numpy as np
import joblib
from acoustics import MODEL
from audio_only import measure,spans,analyze,load_models

class Tests(unittest.TestCase):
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
