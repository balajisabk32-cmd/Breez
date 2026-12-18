# Breez offline comparison

Each event matches at most one reference within 150 ms. The 50 RDA recordings from February 5 and 6 were excluded from training but inspected during development. Results are exploratory. Micro F1 counts starts and ends separately.

## RDA recordings

| Event | v3 recall / precision | v4 recall / precision | v3 → v4 matches | v3 → v4 Brier ↓ |
|---|---|---|---|---|
| actuation | 92.6% / 89.3% | 100.0% / 93.1% | 25 → 27 of 27 | 0.0901 → 0.0602 |
| inhale_start | 93.8% / 80.4% | 93.8% / 81.8% | 45 → 45 of 48 | 0.1263 → 0.1125 |
| inhale_end | 91.7% / 78.6% | 89.6% / 78.2% | 44 → 43 of 48 | 0.1400 → 0.1358 |
| exhale_start | 73.9% / 66.3% | 79.5% / 75.3% | 65 → 70 of 88 | 0.1684 → 0.1723 |
| exhale_end | 60.2% / 54.1% | 60.2% / 57.0% | 53 → 53 of 88 | 0.2452 → 0.2538 |

v3 scored 232/299 references, 336 predicted, micro F1 73.1%.

v4 scored 238/299 references, 325 predicted, micro F1 76.3%.

The change was +3.2 percentage points. The descriptive 95% interval from 10,000 paired file resamples runs from -1.3 to +7.6 points. It includes zero. This does not account for tuning on the same files or repeated speakers.

Brier scores cover emitted events only. v4 retains the press peak and calibrates breath timing. A lower score indicates less squared error.

| Timing or control | v3 | v4 |
|---|---|---|
| duration within 150 ms | 38/48 (47 scored) | 39/48 (47 scored) |
| coordination within 150 ms | 18/23 (19 scored) | 18/23 (21 scored) |
| original paired onsets | 16/21 | 15/21 |
| expanded paired onsets | 66/126 | 70/126 |
| Control clips triggering | 0/79 | 1/79 |
| Kitchen-only markers in 100 seconds | 0 | 0 |

Both overlap checks reuse February 6 clips. The original uses delays from 0 to 300 ms. The expanded check uses −250, −100, 0, 100, 250 and 400 ms with variable gain and a simulated mic on alternating trials. A hit requires a scored pair with positive overlap and both onsets within tolerance.

## Simulations on February 6

| Condition | v3 | v4 |
|---|---|---|
| kitchen | 67/112 references, 87 predicted, micro F1 67.3% | 59/112 references, 81 predicted, micro F1 61.1% |
| mic | 84/112 references, 121 predicted, micro F1 72.1% | 96/112 references, 131 predicted, micro F1 79.0% |
| Mic, gain control and quantization | 48/112 references, 114 predicted, micro F1 42.5% | 51/112 references, 118 predicted, micro F1 44.3% |

Matched references by event are shown below.

| Event | Kitchen v3 → v4 | Mic v3 → v4 | Mic with gain control v3 → v4 |
|---|---|---|---|
| actuation | 9 → 12 of 12 | 8 → 10 of 12 | 0 → 2 of 12 |
| inhale_start | 19 → 17 of 21 | 20 → 20 of 21 | 8 → 6 of 21 |
| inhale_end | 18 → 17 of 21 | 19 → 19 of 21 | 9 → 8 of 21 |
| exhale_start | 12 → 7 of 29 | 21 → 25 of 29 | 17 → 22 of 29 |
| exhale_end | 9 → 6 of 29 | 16 → 22 of 29 | 14 → 13 of 29 |

The standalone hiss rule located both boundaries within 50 ms for 43/50 synthetic broadband bursts. It triggered on 0/50 isolated clicks. This cannot validate real spray or medication delivery. No simulation measures 15 cm phone performance.

## DPI-Watch

The dedicated breathing model trained on subjects 1–5. Only subjects 6 and 7 (21 files) are used below. The default detectors have no watch training.

| Event | v3 recall / precision | v4 recall / precision | Watch model recall / precision | Watch matches |
|---|---|---|---|---|
| inhale_start | 0.0% / — | 0.0% / — | 90.5% / 82.6% | 19/21 |
| inhale_end | 0.0% / — | 0.0% / — | 81.0% / 73.9% | 17/21 |
| exhale_start | 0.0% / 0.0% | 0.0% / — | 50.0% / 51.2% | 21/42 |
| exhale_end | 0.0% / 0.0% | 0.0% / — | 19.1% / 19.5% | 8/42 |

A dash means no predictions. The watch mode suppresses pMDI presses. See [v3](compare-v3.json), [v4](compare-v4.json) and [simulated checks](proxies.json) for counts and the full 71-file transfer test.
