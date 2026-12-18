# Breez audio V6

Use V6 for offline demo integration. It is the default in the Python API, WAV command
and laptop recorder. The model processes a complete recording on CPU. Android native
inference and continuous streaming are outside this release.

## Start

From the extracted package folder or the workspace ml folder, use Python 3.13
in an isolated environment. The tested versions are pinned. Load only trusted joblib files.

```powershell
python -m pip install -r requirements-integration.txt
python test_integration.py
python detect.py recording.wav --out audio.json
```

For repeated requests, initialize once and process one WAV per call.

```python
from audio_only import load_models, analyze
from acoustics import read

model = load_models()
timeline = analyze(read("recording.wav"), model)
```

Use PCM WAV input at 8 kHz or higher, at least 0.5 seconds. The reader mixes channels
to mono and resamples to 8 kHz. See [schema 1.0](audio.schema.json) and [sample](reports/example-v6.json).
Keep the entire models directory with the Python files. The older versions remain
available for comparison through the version argument. No training datasets are needed.

## Integration rules

- All times are relative to the first WAV sample. For vision association, supply the actual
  session offset. The optional fuse_v5.py adapter expects a verified shared clock.
- Use the per-inhale fields. A negative press_delta_ms means the press came first.
  Preserve nulls and ambiguous or truncated results. If unscored is true, do not
  assign a coordination score. The 150 ms tolerance is an engineering convention.
- Actuation and hiss_candidate describe acoustic evidence. Neither establishes dose
  delivery. A quiet interval cannot verify a breath hold. Do not derive a clinical grade.
- Confidence is a ranking aid. V6 retains frame peaks except for an exhale-end
  sigmoid fitted on February 2 and 8. The algorithm selects the mapping using development
  results. Do not display scores as validated probabilities. They do not control pairing.
- V6 preserves V4 press gating. When press and inhale evidence coincide, it blends
  onset estimates from both models and the center of the early press evidence.
  V5 controls breath boundaries and nuisance rejection for breaths. No camera input
  is needed for the audio model.

## Scope

See [results and remaining limitations](reports/v6.md). This release is for the
noncommercial demo. The inference code uses trained models based on RDA, DEMAND,
ESC-50 by Karol J. Piczak and the Free Spoken Digit Dataset. See
[ESC-50](https://github.com/karolpiczak/ESC-50) and
[FSDD](https://github.com/Jakobovski/free-spoken-digit-dataset). Check dataset terms
before redistributing the models. Raw recordings are excluded.
