# Nithin: audio ML (detector, training, evaluation)

You own the part that hears the inhaler: given 10 seconds of phone audio, find **when the canister was pressed**, **when the breath in started and ended**, and **how long the breath was held**. Everything else (app, camera, scoring, speech) uses your output.

Deadline for Round 2: everything frozen **19 Dec 20:00**, submitted **20 Dec by 15:00 IST**. If a day slipped, keep the order below and drop the items marked *stretch*.

---

## 0. Read this first: what NOT to build

- **Do not train a big model.** We will have about 150–250 puffs from 8 people. That is enough for small features and a tiny classifier, not for a CNN or Transformer from scratch.
- **Timing comes from signal processing, not the classifier.** We need inhale onset within 150 ms. Classifier windows (YAMNet uses 0.975 s windows) are too coarse for that. Use the classifier only to answer "is this a breath / an inhaler press or just noise?", and take the exact time from an onset detector.
- **No public dataset fits our case** (phone standing 15–30 cm away, bare pMDI). Our own recordings are the dataset. Public sets are only sanity checks (section 3).
- **Do not claim**: exhale-first, lip seal, flow in L/min. Research shows audio is weak for these (Taylor 2018: exhalation sensitivity 41%, PPV 24%).
- The teammate-found model *Breathing Classification V2* (github.com/piotrsulewski/breathing-classification-v2) is a **candidate to test**, not to integrate blind. Its README gives no accuracy numbers, it was trained on normal breathing, not inhaler puffs, and the weights' licence is unstated. Test it on our spike data in Python (section 6). Use it only if it beats our detector.

## 1. What you deliver (definition of done)

| # | Deliverable | Path in repo | Due |
|---|---|---|---|
| 1 | Spike verdict (path A or fallback B) | `ml/reports/spike.md` | 17 Dec 22:30 |
| 2 | Label converter + clean label CSV | `ml/scripts/labels_to_csv.py`, `ml/labels/labels.csv` | 18 Dec 12:00 |
| 3 | Python reference detector | `ml/detector/detect.py` | 18 Dec 14:00 |
| 4 | Tiny classifier + export | `ml/models/event_gate.tflite` or `event_gate.json` | 18 Dec 23:00 |
| 5 | Kotlin port of the detector + JUnit test that matches Python | `app/src/main/java/.../audio/InhalerDetector.kt`, `app/src/test/.../InhalerDetectorTest.kt` | 19 Dec 12:00 |
| 6 | Evaluation script + final metrics | `ml/scripts/evaluate.py`, `ml/reports/metrics.csv`, `ml/reports/confusion_*.png` | 19 Dec 18:00 |
| 7 | Model card | `ml/MODEL_CARD.md` | 19 Dec 20:00 |

## 2. Shared contract (same text in all three docs: do not change without telling the others)

**Audio format:** WAV, 16 kHz, mono, 16-bit PCM.

**File name:** `S{speaker:02d}_d{distance_cm}_{noise}_{condition}_r{rep:02d}.wav`
- noise: `quiet`, `fan`, `tv`, `street`
- condition: `ok`, `early` (press before breathing in), `late` (press well after breathing in started), `short` (inhale < 2 s), `nohold`, `headdown`
- example: `S03_d15_fan_early_r07.wav`

**Label CSV** (`ml/labels/labels.csv`): `file,event,t_ms,rater`
- event: `actuation`, `inhale_start`, `inhale_end`, `next_breath` (first breath after the hold)
- t_ms: milliseconds from the start of the WAV (after clap sync)

**Detector output (Python and Kotlin must be identical):**
```json
{"events":[{"type":"actuation","t_ms":3120,"conf":0.93},{"type":"inhale_start","t_ms":3010,"conf":0.81},{"type":"inhale_end","t_ms":6200,"conf":0.77},{"type":"next_breath","t_ms":12400,"conf":0.6}],
 "noise_floor_db":-52.1,"breath_heard":true}
```
Missing events are left out. `breath_heard=false` makes the app say "I could not hear your breath, move the phone closer".

**Raw audio never goes into the public repo.** Volunteers' voices and breaths are personal data, and the event terms ban others' personal data in submissions. `ml/data/` is in `.gitignore`; only labels, scripts, metrics and the model are committed.

## 3. Datasets: what exists and what we use

| Dataset | What it is | Licence | Use |
|---|---|---|---|
| **Our recordings** (Santhosh runs collection) | 8+ adults × ~16 puffs × 2 distances, trainer/empty pMDI, 4 noise conditions, phone on a stand | Ours (consent line read on each recording) | **Main training and test data** |
| Our noise clips | 5–10 min each of fan, TV, street, crowd recorded on the same phone | Ours | Augmentation (mix in at different SNRs) |
| RDA, IEEE DataPort (ieee-dataport.org/node/9080) | pMDI audio, 3 subjects, mic attached to the inhaler, 8 kHz, controlled room | CC BY 4.0, login needed | Optional sanity check: does our actuation detector fire on their clicks? Do not train on it (different distance and sample rate) |
| DPI-Watch, Zenodo (zenodo.org/records/15221786) | Dry-powder inhaler, smartwatch | CC BY 4.0 | Skip: wrong inhaler type |
| YAMNet (AudioSet, 521 classes) | Pretrained general sound model; useful classes: Breathing (36), Gasp (39), Sniff (45), Hiss (79), Spray (447), Clicking (485), Silence (494). No "inhaler" class | Apache 2.0 | Embeddings for the event gate (section 5, option B) |
| ESC-50 | Environmental sounds | **CC BY-NC** (non-commercial) | Avoid in anything we ship; record our own noise instead |
| Breathing Classification V2 | Transformer, inhale/exhale/silence, 44.1 kHz, 0.3 s chunks | Code MIT, weights unclear | Test only (section 6) |

A research finding that matters: a model trained on one device dropped to F1 0.55 on another device, and about 1 minute of target-device audio brought it back to 0.94 (arXiv 2504.11246). So **always test on speakers and a phone not used for training**, and keep a 1-minute calibration clip from the finale phone (iQOO 16) in mind.

## 4. Day plan

### 17 Dec (evening): spike, the go/no-go gate
1. Get the 60 spike WAVs from Santhosh: 30 puffs at 15 cm, 30 at 30 cm, quiet and fan, plus the reference recordings from the second phone held at the inhaler.
2. Open them in Audacity, view as **spectrogram**. Mark actuation and inhale start on a label track (Ctrl+B), using the reference recording to confirm.
3. Count: actuation visible in ≥28/30 at **both** distances? Inhale onset visible and within 150 ms of the reference in ≥24/30 at **15 cm**?
4. Write `ml/reports/spike.md` with the counts and 2 screenshots of spectrograms (one good, one bad).
   - **Pass → path A:** score coordination from audio.
   - **Actuation passes but inhale fails → fallback B:** the app tells the user to breathe in audibly through the mouth, says "I could not hear your breath" when it's below threshold, and scores only what we can hear. Tell Balaji and Santhosh immediately: it changes the UI text and the claims.

### 18 Dec
- 08:00–12:00: label converter (Audacity label .txt → CSV), sync by the clap (largest transient in the first 2 s = 0 ms).
- 12:00–14:00: Python reference detector (section 5).
- 14:00–17:00: label Santhosh's session 1 (speakers 1–4). Santhosh labels 20% of the same files independently for rater agreement.
- 17:00–23:00: train the event gate on speakers 1–6, test on 7–8. Compare pure-DSP vs DSP+gate. Keep whichever has the better inhale-onset error on held-out speakers.

### 19 Dec
- 08:00–12:00: Kotlin port + JUnit test (section 7). Hand to Balaji.
- 12:00–16:00: help Santhosh with live validation: run the app log through `evaluate.py`.
- 16:00–18:00: final metrics, confusion matrices, model card.
- 20:00: freeze.

### 20 Dec
- Check every number in README/deck matches `metrics.csv`. Nothing new.

## 5. How to build the detector (the actual method)

**Framing:** 25 ms windows, 10 ms hop, Hann window, FFT 512 at 16 kHz.

**Per-frame features** (choose ones that are easy to compute identically in Kotlin):
- RMS energy in dB
- Band energies: 100–1000 Hz, 1–4 kHz, 4–8 kHz (dB). The bands are a starting guess: check on the spectrograms where the spray hiss and the breath sit and adjust.
- Spectral flux (sum of positive magnitude differences frame to frame)
- Spectral centroid, zero-crossing rate

**Noise floor:** median RMS of the first 1.5 s (the app asks the user to stay still during a 3-2-1 countdown), updated slowly.

**Actuation:** the strongest spectral-flux peak that is ≥ X dB above the floor across bands, followed by ≥ 200 ms of elevated 4–8 kHz energy (the spray). Tune X on the spike data.

**Inhale:** search −2.5 s to +3 s around the actuation. Inhale start = first frame where breath-band energy (pick the band from the spectrograms) stays above floor + Y dB for ≥ 300 ms; inhale end = when it falls below floor + Y/2 for ≥ 300 ms. Mask the spray frames (actuation to +500 ms) because the hiss hides the breath.

**Hold:** from inhale_end to the next frame run above floor + Y for ≥ 300 ms (next_breath), capped at 15 s. If the recording ends first, report hold as "≥ N s".

**Event gate (classifier).** Pick one, compare on held-out speakers:
- **Option A (laziest, recommended first):** 0.5 s windows (hop 0.1 s) → mean/std of the frame features + 13 MFCC → `sklearn` LogisticRegression or GradientBoosting, classes `actuation / breath / other`. Export LogisticRegression weights to `event_gate.json` (the Kotlin port is a dot product). Watch out: MFCC from librosa ≠ MFCC you write in Kotlin. If you use MFCC, port the exact same mel filter bank, or drop MFCC and use only the band energies.
- **Option B:** YAMNet TFLite (takes raw 16 kHz waveform, 15600 samples per window, about 12 ms on a Pixel 6 CPU) → 1024-d embedding → small Keras dense head → one combined `.tflite` (follow the TensorFlow tutorial "Transfer learning with YAMNet for environmental sound classification"). No feature-parity problem, because YAMNet computes its own features inside. Bigger and coarser in time.

**Augmentation for training only:** mix our noise clips at SNR 20, 10 and 5 dB; gain ±6 dB; time shift ±300 ms. Never augment the test set.

**Split:** leave-one-speaker-out (or train 1–6, test 7–8). Never put the same speaker in train and test.

## 6. Test Breathing Classification V2 (1 hour, 18 Dec, optional)
- Clone the repo, read `docs/` for its real reported numbers and test setup, and note them in `ml/reports/bcv2.md`.
- Resample our spike WAVs to 44.1 kHz, run its inference, and take the first "inhale" chunk as inhale_start.
- Compare its inhale-onset error with our detector's on the same files. Adopt it only if it's clearly better, and then:
  1. export to ONNX;
  2. Balaji adds `com.microsoft.onnxruntime:onnxruntime-android`;
  3. credit it in `THIRD_PARTY.md`;
  4. ask the author about the weights' licence.

## 7. Kotlin port (so the phone gives the same answer as Python)
- `InhalerDetector.detect(pcm: ShortArray, sampleRate: Int = 16000): DetectorResult`, returning the JSON contract in section 2.
- FFT: use a small pure-Kotlin FFT (write a radix-2 one, ~40 lines) rather than adding a library.
- **Parity test:** commit 3 short test WAVs made from team members only (no volunteers' audio) plus the Python output JSON. The JUnit test runs the Kotlin detector and asserts each event is within **20 ms** of Python's.
- Runtime budget: a 10 s clip should be processed in < 200 ms on a mid-range phone. Log it.

## 8. Metrics to report (and nothing more)
`evaluate.py` reads `labels.csv` + detector outputs and writes `metrics.csv`:
- Actuation detected: hits / total, at 15 cm and at 30 cm.
- Timing error (ms) for actuation and inhale_start: median and 90th percentile.
- Per-step confusion matrix (coordination ok/early/late, inhale short/ok, hold short/ok), with sensitivity and specificity, **on held-out speakers**.
- Cohen's kappa, app vs rater consensus, with rater-vs-rater kappa beside it (`sklearn.metrics.cohen_kappa_score`).
- Always state n. With 8–10 examples per error, the confidence interval is about ±25 points. Say so in the model card.

For context: the closest published validation (BreatheSuite, 30 adults, 90 doses) had kappas as low as 0.07 for coordination. Honest moderate numbers are fine.

## 9. Codex prompts you can paste

1. "In `ml/scripts/labels_to_csv.py`, convert Audacity label .txt files (start\tend\tlabel) in `ml/labels/raw/` to one CSV `file,event,t_ms,rater`. File stem = WAV name. Shift times so the clap (largest abs-amplitude peak in the first 2 s of the WAV in `ml/data/raw/`) is 0 ms. Add a pytest with one fake label file."
2. "Write `ml/detector/detect.py` implementing the detector in docs/team/01-nithin-ml.md section 5 with numpy and soundfile only. CLI: `python detect.py file.wav --out file.json`. Output must match the JSON contract in section 2. Add a pytest on a synthetic WAV (noise + a click at 2.0 s + band-limited noise burst 1.8–4.8 s)."
3. "Write `ml/scripts/evaluate.py`: read labels.csv and a folder of detector JSONs; compute the metrics in section 8; write metrics.csv and confusion-matrix PNGs with matplotlib. Leave-one-speaker-out, where speaker comes from the file name."
4. "Port `ml/detector/detect.py` to Kotlin `InhalerDetector.kt` (no third-party libraries; include a radix-2 FFT). Add a JUnit test that loads `app/src/test/resources/*.wav`, runs the detector and asserts each event is within 20 ms of the matching `*.json`."

Always review Codex output against this doc: the thresholds are ours to tune, and Codex will invent defaults.

## 10. Model card (`ml/MODEL_CARD.md`) sections
- What it detects
- Data: n speakers, n puffs, distances, noise conditions, phone model
- Method
- Results table from metrics.csv
- Known limits: bare pMDI inhale is quiet; one phone model; healthy adults, not patients; no spacer, no DPI
- What it must not be used for: diagnosis, dosing
- Licences
