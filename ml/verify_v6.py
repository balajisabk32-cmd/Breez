"""Check the V6 release against the frozen development reports. No training."""
import json
from pathlib import Path
from jsonschema import Draft202012Validator

root=Path(__file__).resolve().parent

def read(name):
    return json.loads((root/'reports'/name).read_text())

def verify():
    v4,v5,v6=[read(f'compare-{k}.json') for k in ('v4','v5','v6')]
    assert v6['clean']['events']['actuation']==v4['clean']['events']['actuation']
    for kind,metrics in v5['clean']['events'].items():
        if kind!='actuation':assert v6['clean']['events'][kind]==metrics
    for key in ['original','expanded']:
        assert v6[key]['paired']>=max(r[key]['paired'] for r in [v4,v5])
    controls=v6['controls']
    assert not controls['external_triggered'] and not controls['kitchen_markers']
    assert not any(c['clips_triggering'] for c in controls['original'].values())
    predictions=read('predictions-v6.json')
    assert len(predictions)==50
    validator=Draft202012Validator(json.loads((root/'audio.schema.json').read_text()))
    for result in predictions.values():
        validator.validate(result)
        assert result['confidence_kind']=='event_timing_150ms'
        for event in result['events']:
            if event['type'] not in ('hiss_candidate','exhale_end'):
                assert event['conf']==event['frame_score']
    assert read('example-v6.json')==predictions['_f1/rec2018-02-06_10h28m57.917s.wav']
    print('V6 event counts, controls, schema, score policy and example verified.')

if __name__=='__main__':verify()
