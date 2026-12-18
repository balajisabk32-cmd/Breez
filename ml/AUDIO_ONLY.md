# Inhaler Ear audio-only detector

Use [V6 for integration](INTEGRATION.md). V4 is available through `--version v4`.
See [experimental V5](V5.md) for opt-in commands and
[the V4 versus V5 comparison](reports/v5.md) for development results.

## Current local version

### Reproduce V6 in the development workspace

Start with the existing V4 and V5 weights and local evaluation datasets. Run
`python ml/calibrate_events.py --version v6` to fit the exhale-end mapping,
then `python ml/compare.py v6`. Recreate the example using
`python ml/detect.py ml/data/rda/_f1/rec2018-02-06_10h28m57.917s.wav --out ml/reports/example-v6.json`.
Use `python ml/verify_v6.py` to check the release and `python ml/package_v6.py`
to regenerate the report and runtime ZIP. The release check compares the stored
development counts and schema. It cannot establish generalization.

### Laptop test

Run from the repository root with the inference dependencies installed.
Microphone capture also requires `python -m pip install sounddevice`.

```powershell
python ml/laptop_test.py --mic --seconds 15
python ml/laptop_test.py --wav "C:\path\to\recording.wav"
```

The microphone command waits for Enter before recording. Detection runs after recording
finishes. WAV captures and JSON results stay in the ignored `ml/data/laptop-tests/` folder.
The WAV command analyzes an existing recording without opening the microphone.

## Previous V4 workflow

See [paired comparison](reports/comparison.md) and the [model card](MODEL_CARD.md).
Use `--version v3` to reproduce the previous detector. Use `--version watch` only for
experimental DPI-Watch breath timing. This mode returns frame scores, suppresses presses
and cannot score coordination. The input device is never guessed.

Run from the workspace root with the existing local datasets and v3 artifacts.
Training the CNNs also needs PyTorch (tested with 2.7.1+cu118). Inference uses NumPy
and SciPy with the existing scikit-learn dependencies. The GPU export is portable to CPU.

```powershell
python ml/acoustics.py --clean-support
python ml/train_temporal.py
python ml/train_overlap.py
python ml/calibrate_events.py
python ml/compare.py
python ml/proxies.py
python ml/paired_bootstrap.py
python ml/summarize.py
python ml/test_audio_only.py
```

To evaluate the included weights, start at compare.py. The calibration script now writes
only v4 timing estimates. The v3 baseline needs its original models/timing.json.
The scripts below that write unversioned benchmark reports predate v4. Keep those
reports as historical snapshots when comparing versions.

## Earlier workflow and interface

Run from D:\BREEZ in PowerShell. The fitted models are included locally. Tests also require jsonschema 4.x. Python dependencies are NumPy, SciPy, scikit-learn and joblib as listed in MODEL_CARD.md.

```powershell
python ml/detect.py ml/data/rda/_f1/rec2018-02-06_10h28m57.917s.wav --out ml/reports/example.json
python ml/bench_audio.py
python ml/get_interference.py
python ml/validate_audio.py
python ml/external_test.py
python ml/report_audio.py
python ml/test_audio_only.py
```

Use any PCM WAV lasting at least 0.5 s with a sample rate of 8 kHz or higher. For retraining, restore RDA, the annotation CSV and the DEMAND channel as described in [datasets](DATASETS.md). Run these scripts in order.

```powershell
python ml/get_interference.py
python ml/acoustics.py
python ml/refine.py
python ml/boundaries.py
python ml/interference.py
python ml/calibrate_events.py
```

The external benchmark also requires [DPI-Watch](https://zenodo.org/records/15221786). Its checksum is verified before scoring.

```powershell
curl.exe -fLsS 'https://zenodo.org/records/15221786/files/DPI-Watch.zip?download=1' -o ml/data/DPI-Watch.zip
```

## Interpretation

The program analyzes a whole WAV offline. It uses 25 ms frames every 10 ms, spectral bands, flatness, relative energy, temporal context and a rolling noise estimate. The time grid does not imply 10 ms accuracy. Gross clipping, extremely weak signals and low contrast cause rejection. An independent transition model refines the timing of presses and exhalations. A separate forest filters cough and sneeze candidates.

The new detector uses three histogram gradient boosting classifiers on 154 features. Each learns an independent sound indicator. The earlier primary forest contributes 35% of the detection score except where the new model indicates simultaneous breath and press activity. Hysteresis recovers quiet edges. Gaps in press activity up to 210 ms are merged, which can hide closely spaced clicks.

Sigmoid calibration uses the February 2 and 8 recording dates excluded from fitting the new classifiers. The support forest previously saw those dates. The frame Brier scores evaluate the three independent sound models. Separate event Brier scores compare the peak frame score with regularized sigmoid estimates of a match within 150 ms, conditional on emitting an event. Lower is better.

## Team interface

Use [schema 1.0](audio.schema.json) and the [example](reports/example.json). All times are integer milliseconds from WAV start. Intervals include the start and exclude the end. To combine video, add the known recording start offset to each timestamp. If the two start times are unknown, leave alignment unresolved. No wall-clock sync is assumed.

- `breath_heard` indicates an inhale candidate. `unscored` means there is no usable press and inhale pair or the recording failed quality checks. Inspect each inhale separately. Missing values are null, including unavailable quiet durations.
- `frame_score` is the peak smoothed frame score. `conf` estimates event timing reliability on RDA. Neither establishes correct technique. Hiss candidates carry no confidence score.
- A press is eligible from 2 s before inhale onset to the earlier of 3 s after onset or 600 ms after the end. Multiple candidate presses or competing breaths prevent scoring.

- Event times start at WAV sample zero. Actuation is an acoustic candidate. A separate hiss candidate requires a sustained noise-like high-frequency burst inside a press. RDA lacks separate spray labels, so this heuristic cannot confirm drug release.
- Each inhale reports duration, the next detected breath, and any observed quiet interval beginning within 200 ms of the inhale ending. A truncated quiet interval is a lower bound. Silence cannot verify a breath hold.
- Press delta equals press onset minus inhale onset. Negative means press first. Differences within 150 ms are reported as uncertain order. This tolerance is an engineering convention. Overlap is the intersection of the two sound intervals. Ambiguous or incomplete matches return null. No clinical technique grade or dosing inference is made.
- Training includes simulated gain loss, reflections and background noise. There is no mapping from gain loss to actual phone distance.

## Evaluation

The support forest used 308 recordings. The new classifiers used 260, plus 48 for calibration. February 5 and 6, 2018 were excluded from training but inspected during development. These are exploratory comparisons, with no independent phone or speaker evaluation. Scoring matches predictions to annotations one-to-one within 150 ms. See [final counts](reports/audio-only.json), [prior baseline](reports/baseline-v2.json) and [extended validation](reports/validation.json).

Duration and coordination errors are conditional on matching an inhale start within 500 ms. Eligible coordination references require a unique pair within the pairing window. Unmatched cases stay in the eligible denominator. The microphone simulation uses a random symmetric FIR response with low-frequency suppression and variable mid/high gain below 4 kHz. It is not fitted to a phone. Hiss requires at least 70 ms of high-band broadband activity within an actuation and at least 65% support. The available annotations cannot validate spray identification separately.

The [combined report](reports/accuracy.md) includes development and external checks. [ESC-50](https://github.com/karolpiczak/ESC-50) by Karol J. Piczak provides 48 cough and sneeze training clips from folds 2 through 4, 25 original distractors from fold 1 and 24 independent fold 5 clips. Keep the demo noncommercial. The [Free Spoken Digit Dataset](https://github.com/Jakobovski/free-spoken-digit-dataset) contributes 10 Jackson and 10 Nicolas clips for testing. Spoken digits do not represent conversation. The ten simulated tap sequences do not cover all surfaces.

DPI-Watch provides independent dry-powder inhaler recordings from a watch. Only breathing annotations are comparable. The primary model failed to transfer to this device. All downloaded audio stays under the local data directory.
