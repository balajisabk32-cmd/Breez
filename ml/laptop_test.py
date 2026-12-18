"""Run the offline Breez detector on a WAV or an explicitly requested mic capture."""
import argparse
import json
from datetime import datetime
from pathlib import Path

from scipy.io import wavfile
from acoustics import ROOT, read
from audio_only import analyze, load_models, DEFAULT_VERSION


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument('--mic', action='store_true')
    source.add_argument('--wav', type=Path)
    parser.add_argument('--version', choices=('v4','v5','v6'), default=DEFAULT_VERSION)
    parser.add_argument('--seconds', type=int, default=15, choices=range(1, 121), metavar='1-120')
    args = parser.parse_args()
    directory = ROOT/'data'/'laptop-tests'
    directory.mkdir(parents=True, exist_ok=True)
    if args.mic:
        import sounddevice as sd
        device = sd.query_devices(kind='input')
        rate = int(device['default_samplerate'])
        print('Input:', device['name'])
        print('Local recording folder:', directory)
        input(f'Press Enter to record for {args.seconds} seconds or Ctrl+C to cancel. ')
        print('Recording...', flush=True)
        samples = sd.rec(rate*args.seconds, samplerate=rate, channels=1,
                         dtype='int16', blocking=True)
        path = directory/datetime.now().strftime('mic-%Y%m%d-%H%M%S-%f.wav')
        wavfile.write(path, rate, samples)
        print('Saved:', path)
    else:
        path = args.wav
    print('Analyzing with Breez', args.version, flush=True)
    result = analyze(read(path), load_models(version=args.version))
    print('Score type:',result['confidence_kind'])
    output = directory/(path.stem+datetime.now().strftime('-%Y%m%d-%H%M%S-%f.json'))
    output.write_text(json.dumps(result, indent=2, allow_nan=False))
    for flag in result['quality_flags']:
        print('Audio quality warning:', flag)
    if not result['events']:
        print('No events detected.')
    for event in result['events']:
        score = f"{event['conf']:.2f}" if 'conf' in event else 'unscored'
        print(f"{event['t_ms']/1000:7.2f} s  {event['type']:18s} {score}")
    for row in result['inhales']:
        print('Inhale duration (ms):', row['duration_ms'], '| Coordination:', row['coordination'],
              '| Press minus inhale onset (ms):', row['press_delta_ms'])
    print('Full results:', output)


if __name__ == '__main__':
    main()
