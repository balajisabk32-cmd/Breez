"""Smoke checks using only the integration package, without private recordings."""
import json
import unittest
from pathlib import Path
import numpy as np
from jsonschema import Draft202012Validator
from audio_only import analyze, load_models, DEFAULT_VERSION

class Integration(unittest.TestCase):
    def test_default(self):
        self.assertEqual(DEFAULT_VERSION,'v6')
        model=load_models()
        self.assertTrue(model['integrated'])
        self.assertEqual(len(model['timing']),5)
        schema=json.loads(Path(__file__).with_name('audio.schema.json').read_text())
        validator=Draft202012Validator(schema)
        rng=np.random.default_rng(66)
        x=rng.normal(0,.0001,32001)
        x[10000:17000]*=120
        for signal in [x,np.zeros(4800)]:
            result=analyze(signal,model)
            validator.validate(result)
            json.dumps(result,allow_nan=False)
            self.assertEqual(result['confidence_kind'],'event_timing_150ms')
            self.assertEqual(result['duration_ms'],round(len(signal)/8))
            if not signal.any():
                self.assertTrue(result['unscored'])
                self.assertFalse(result['events'])

if __name__=='__main__':unittest.main()
