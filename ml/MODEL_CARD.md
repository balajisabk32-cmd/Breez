# Breez offline audio timeline

## Integration release V6

[Integration instructions](INTEGRATION.md) and [paired evaluation](reports/v6.md).
V6 combines V4 press proposals and V5 breathing, with conditional overlap timing
and only an exhale-end confidence correction. The V4 and V5 snapshots below are historical.

## Local v4

See the [before and after results](reports/comparison.md) and [commands](AUDIO_ONLY.md).
V4 keeps v3's refined classifiers, boundary features and interference gate.
It replaces the support forest with models/v4/primary.joblib trained on 260 recordings.
The February 2 and 8 dates are excluded from the forest and neural networks and used for
calibration and timing development. Frame and event calibrators share these dates.
The press confidence uses an identity mapping of the blended frame peak. It is a
heuristic reliability estimate. The four breath confidence mappings use regularized logits.

The three exported NPZ files contain weights for seven dilated convolutional layers
with separate sigmoid outputs. They operate on 24 log-Mel bands with time and frequency
means removed in separate channels. The offline model has access to future frames.

- rda.npz uses 260 training recordings and 48 ESC-50 negatives. The 1,600 batches
  include 12,800 synthetic draws with occasional component dropout, plus real crops.
  Perturbations include gain, kitchen noise, reflections, filtering and compression.
- overlap.npz uses 25,600 synthetic draws including single-source controls. It refines
  the time of a press when inhale evidence is present. Synthetic boundaries can be
  easier to locate than real sounds because of waveform cuts.
- watch.npz uses 50 DPI-Watch recordings from subjects 1–5. It has no pMDI press output.
  Subjects 6 and 7 are held out for comparison. This is supervised adaptation to a
  specific dataset. The full 71-file zero-shot test uses only the RDA detectors.

The 50 RDA evaluation files were reviewed across multiple development iterations.
No result establishes speaker-independent generalization, smartphone performance,
distance, spray accuracy or a clinical outcome. Retain the ESC-50 usage restrictions below.

## Previous v3

The demo entry point is [detect.py](detect.py). It reads a complete WAV and emits [timeline v1.0](audio.schema.json). See [evaluation](reports/accuracy.md), [example output](reports/example.json) and [reproduction instructions](AUDIO_ONLY.md). Use trusted local joblib artifacts only.

## Active models

| Artifact | Role | Inputs used for fitting |
|---|---|---|
| primary.joblib | Support forest | 308 RDA recordings outside the evaluation dates |
| refined.joblib | Three independent frame classifiers and sigmoid calibration | 260 RDA files, simulated mixtures and acoustic perturbations, 48 calibration files |
| edges.joblib | Press onset and exhale boundaries | Same 260 files, perturbations and 850 synthetic trials |
| exhale_gate.joblib | Reject cough and sneeze patterns | 470 RDA exhale examples and 48 ESC-50 clips from folds 2 through 4 |
| timing.json | Estimate timing reliability per event type | February 2 and 8, 2018, the same 48 calibration files |

Calibration overlaps the support forest training set. The two evaluation dates were excluded from fitting but used for development. Reported results are exploratory. Timing confidence estimates can be worse than frame scores for some classes. Unseen ESC-50 fold 5 and a second spoken-digit speaker test false alarms only. The separate DPI-Watch test exposed severe microphone and inhaler mismatch.

The demo processes 8 kHz mono audio offline. It cannot establish dose delivery, verify breath holding or measure phone distance. There are no separate reference times for the mechanical click and spray. In noisy audio, missed events and ambiguous pairings are common. A quiet interval is an acoustic observation. No clinical score should be derived from it.

The ESC-50 filter is for noncommercial demo evaluation. Review attribution and dataset terms before distributing trained weights. See [sources](AUDIO_ONLY.md).

# Legacy RDA four-class classifier

The [Python model](models/event_gate.joblib) classifies one 0.5-second audio window as Drug (actuation sound), Inhale, Exhale or Noise. It does not locate events in a stream, assess breath holds or verify a dose.

## Data and preprocessing

[RDA source and citation](DATASETS.md). From 358 labelled WAV files, take one 4,000-sample window centered on each annotated interval, shifting inward at file boundaries. Short events include surrounding context. Keep the original 8 kHz mono PCM16. Of 1,637 annotations, remove one repeated noise example and both rows for a window labelled as both inhale and exhale. This leaves 1,634 windows. Exclude the separate 2,000 short clips because source overlap cannot be ruled out. No synthetic augmentation or DEMAND noise was used.

Remove DC offset and compute 25 ms Hann frames every 10 ms, 256-point FFT, 13 MFCCs, spectral centroid, flux, zero crossing rate and log energy. Aggregate frame statistics give 85 features. The cached features and metadata are in data/rda_features.npz. Class-balanced Extra Trees uses 160 trees, maximum depth 18, minimum leaf size 2 and seed 42.

## Cross-validation

Each window is predicted once per evaluation by a model that excluded its group. Pooled results weight windows equally. The saved classifier was subsequently trained on all clean windows and checked after reload.

| Group held out | Correct | Accuracy | Macro F1 |
|---|---:|---:|---:|
| Each of 10 recording dates | 1,553/1,634 | 95.04% | 95.23% |
| Each of 3 source folders | 1,509/1,634 | 92.35% | 92.13% |

[Class metrics](reports/metrics.csv) · [Predictions](reports/predictions.csv) · [Date confusion matrix](reports/confusion_date.csv) · [Folder confusion matrix](reports/confusion_folder.csv). Matrix rows are actual and columns predicted. In predictions.csv, start, end and window_start use sample indices.

The groups do not establish speaker independence. The _f1 folder supplies 183 of 193 actuation labels. Holding it out leaves only 10 positive examples for training. The mounted microphone and known event locations limit these results to RDA window classification. No independent phone, continuous audio, onset error or clinical performance has been tested. Do not use for diagnosis or dosing.

## Reproduce

Run `python ml/train.py` from the project root with the local RDA ZIP and events_ms.csv present. Tested with Python 3.13, numpy 2.3.5, scipy 1.16.3, scikit-learn 1.7.2 and joblib 1.5.2. From the ml directory, classify an 8 kHz PCM16 array of length 4000 using the local trusted model.

```python
import joblib
from train import features
model = joblib.load("models/event_gate.joblib")
label = model.predict([features(pcm)])[0]
```
