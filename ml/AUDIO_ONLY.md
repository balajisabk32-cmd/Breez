# Inhaler Ear audio-only detector

Run from D:\BREEZ in PowerShell. Both fitted models are included locally. Python dependencies are NumPy, SciPy, scikit-learn and joblib as listed in MODEL_CARD.md.

```powershell
python ml/detect.py ml/data/rda/_f1/rec2018-02-06_10h28m57.917s.wav --out ml/reports/example.json
python ml/test_audio_only.py
python ml/bench_audio.py
python ml/get_interference.py
python ml/validate_audio.py
```

Use any PCM WAV lasting at least 0.5 s with a sample rate of 8 kHz or higher. For retraining run `python ml/acoustics.py` then `python ml/refine.py` with the original local RDA archive, annotation CSV and DEMAND channel. The active files are primary.joblib and refined.joblib. No Java or Android tools are required.

## Interpretation

The program analyzes a whole WAV offline. It uses 25 ms frames every 10 ms, spectral bands, flatness, relative energy, temporal context and a rolling noise estimate. The time grid does not imply 10 ms accuracy. Gross clipping, extremely weak signals and low contrast cause rejection. Model scores are uncalibrated.

The new detector uses three histogram gradient boosting classifiers on 154 features. Each learns an independent sound indicator. The earlier primary forest contributes 35% of the detection score except where the new model indicates simultaneous breath and press activity. Hysteresis recovers quiet edges. Gaps in press activity up to 210 ms are merged, which can hide closely spaced clicks.

Sigmoid calibration uses the February 2 and 8 recording dates excluded from fitting the new classifiers. The support forest previously saw those dates. The reported Brier scores evaluate the new classifiers alone. Lower is better. Event confidence is the peak smoothed calibrated frame score. It cannot be interpreted as a probability that an event was located within 150 ms.

- Event times start at WAV sample zero. Actuation is an acoustic candidate. A separate hiss candidate requires a sustained noise-like high-frequency burst inside a press. RDA lacks separate spray labels, so this heuristic cannot confirm drug release.
- Each inhale reports duration, the next detected breath, and any observed quiet interval beginning within 200 ms of the inhale ending. A truncated quiet interval is a lower bound. Silence cannot verify a breath hold.
- Press delta equals press onset minus inhale onset. Negative means press first. Differences within 150 ms are reported as uncertain order. This tolerance is an engineering convention. Overlap is the intersection of the two sound intervals. Ambiguous or incomplete matches return null. No clinical technique grade or dosing inference is made.
- Training includes simulated gain loss, reflections and background noise. There is no mapping from gain loss to actual phone distance.

## Evaluation

The support forest used 308 recordings. The new classifiers used 260, plus 48 for calibration. February 5 and 6, 2018 were excluded from training but inspected during development. These are exploratory comparisons, with no independent phone or speaker evaluation. Scoring matches predictions to annotations one-to-one within 150 ms. See [final counts](reports/audio-only.json), [prior baseline](reports/baseline-v1.json) and [extended validation](reports/validation.json).

Duration and coordination errors are conditional on matching an inhale start within 500 ms. Eligible coordination references require a unique pair within the pairing window. Unmatched cases stay in the eligible denominator. The microphone simulation uses a random symmetric FIR response with low-frequency suppression and variable mid/high gain below 4 kHz. It is not fitted to a phone. Hiss requires at least 70 ms of high-band broadband activity within an actuation and at least 65% support. The available annotations cannot validate spray identification separately.

Interference testing uses 25 [ESC-50](https://github.com/karolpiczak/ESC-50) clips (Karol J. Piczak, CC BY-NC, evaluation only), 10 [Free Spoken Digit Dataset](https://github.com/Jakobovski/free-spoken-digit-dataset) clips from one speaker and 10 synthetic tap sequences. None is used for training. Downloads stay under ignored data/distractors. Spoken digits do not represent conversation, and the tap results do not cover every physical surface.

The stress test adds 12 dB signal attenuation, synthetic reflections and kitchen noise from a separate portion of DEMAND. The synthetic overlap test mixes 21 breath segments with press sounds, reusing some press segments. It counts a hit only when both onsets match and the predicted intervals overlap. The quiet-room control uses 100 seconds of kitchen background. These tests do not validate physical distance, real simultaneous events or clinical accuracy.
