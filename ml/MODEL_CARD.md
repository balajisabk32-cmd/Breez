# RDA four-class classifier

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
