# Inhaler Ear audio-only detector

Run from D:\BREEZ in PowerShell. Both fitted models are included locally. Python dependencies are NumPy, SciPy, scikit-learn and joblib as listed in MODEL_CARD.md.

```powershell
python ml/detect.py ml/data/rda/_f1/rec2018-02-06_10h28m57.917s.wav --out ml/reports/example.json
python ml/test_audio_only.py
python ml/bench_audio.py
```

Use any PCM WAV lasting at least 0.5 s with a sample rate of 8 kHz or higher. For retraining run `python ml/acoustics.py` with the original local RDA archive, annotation CSV and DEMAND channel. This replaces both Python models. No Java or Android tools are required.

## Interpretation

The program analyzes a whole WAV offline. It uses 25 ms frames every 10 ms, spectral bands, flatness, relative energy, temporal context and a rolling noise estimate. The time grid does not imply 10 ms accuracy. Gross clipping, extremely weak signals and low contrast cause rejection. Model scores are uncalibrated.

The primary forest learns three independent sound indicators. Background is represented by all three being absent. A second forest trained with additional isolated and overlapping sounds supports breath detection during press candidates. Press evidence combines the two forests with weights 0.8 and 0.2. Short gaps in press activity up to 220 ms are merged, which can hide very closely spaced separate clicks.

- Event times start at WAV sample zero. Actuation is an acoustic candidate. A separate hiss candidate requires a sustained noise-like high-frequency burst inside a press. RDA lacks separate spray labels, so this heuristic cannot confirm drug release.
- Each inhale reports duration, the next detected breath, and any observed quiet interval beginning within 200 ms of the inhale ending. A truncated quiet interval is a lower bound. Silence cannot verify a breath hold.
- Press delta equals press onset minus inhale onset. Negative means press first. Differences within 150 ms are reported as uncertain order. This tolerance is an engineering convention. Overlap is the intersection of the two sound intervals. Ambiguous or incomplete matches return null. No clinical technique grade or dosing inference is made.
- Training includes simulated gain loss, reflections and background noise. There is no mapping from gain loss to actual phone distance.

## Evaluation

Training used 308 recordings, excluding the dates February 5 and 6, 2018. Both excluded dates were inspected during development. Treat these as exploratory comparisons, with no independent phone or speaker evaluation. Scoring matches predictions to annotations one-to-one within 150 ms. See [final counts](reports/audio-only.json), [first model](reports/first-pass.json) and [second model](reports/overlap-only.json).

The stress test adds 12 dB signal attenuation, synthetic reflections and kitchen noise from a separate portion of DEMAND. The synthetic overlap test mixes 21 breath segments with press sounds, reusing some press segments. It counts a hit only when both onsets match and the predicted intervals overlap. The quiet-room control uses 100 seconds of kitchen background. These tests do not validate physical distance, real simultaneous events or clinical accuracy.
