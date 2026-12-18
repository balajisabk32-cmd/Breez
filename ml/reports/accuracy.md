# Offline demo evaluation

50 RDA files from February 5 and 6. These dates were inspected during development. Matches require one prediction per annotation within 150 ms. Previous results use v2 on the same recordings.

| Event | Previous hits / predictions | Current hits / predictions | Reference count | Recall | Precision |
|---|---:|---:|---:|---:|---:|
| actuation | 25 / 32 | 25 / 28 | 27 | 92.6% | 89.3% |
| inhale_start | 45 / 56 | 45 / 56 | 48 | 93.8% | 80.4% |
| inhale_end | 43 / 56 | 44 / 56 | 48 | 91.7% | 78.6% |
| exhale_start | 65 / 99 | 65 / 98 | 88 | 73.9% | 66.3% |
| exhale_end | 54 / 99 | 53 / 98 | 88 | 60.2% | 54.1% |

Both synthetic onsets matched in 16 of 21 trials, previously 13. These mixtures reuse RDA clips and only test presses 0 to 300 ms after inhale onset.

| Timing measure | Date | Eligible | Scored | Within 150 ms | Median absolute error | 90th percentile error |
|---|---|---:|---:|---:|---:|---:|
| duration | 2018-02-05 | 27 | 27 | 21 | 96 ms | 271 ms |
| duration | 2018-02-06 | 21 | 20 | 17 | 78 ms | 164 ms |
| coordination | 2018-02-05 | 15 | 13 | 13 | 52 ms | 100 ms |
| coordination | 2018-02-06 | 8 | 6 | 5 | 82 ms | 149 ms |

Errors summarize scored cases only. Eligibility and pairing rules are in [the guide](../AUDIO_ONLY.md).

## Event confidence

Brier score on emitted events, weighted by prediction count. Lower is better. Misses are measured by recall above.

| Event | Frame peak | Event estimate |
|---|---:|---:|
| actuation | 0.0802 | 0.0901 |
| inhale_start | 0.1332 | 0.1263 |
| inhale_end | 0.1544 | 0.1400 |
| exhale_start | 0.2044 | 0.1684 |
| exhale_end | 0.3242 | 0.2452 |

## Perturbations and independent checks

| Event | Kitchen mix hits / references | Simulated mic hits / references | DPI-Watch hits / references |
|---|---:|---:|---:|
| actuation | 9 / 12 | 8 / 12 | Excluded |
| inhale_start | 19 / 21 | 20 / 21 | 0 / 71 |
| inhale_end | 18 / 21 | 19 / 21 | 0 / 71 |
| exhale_start | 12 / 29 | 21 / 29 | 1 / 123 |
| exhale_end | 9 / 29 | 16 / 29 | 0 / 123 |

Both simulated conditions use February 6. The 71 DPI-Watch files use a different device and inhaler. Transfer failed. Watch activation was excluded because it is a different mechanism. No test represents phone distance.

- Original controls including synthetic taps triggered on 0 of 45 clips.
- New external controls triggered on 0 of 34 clips.
- The hiss rule alone fired on 30/30 noise bursts, 0/30 tones and 0/30 clicks. Real spray precision remains unknown.
- Kitchen audio alone yielded 0 event markers over 100 seconds.

See [event counts](audio-only.json), [timing, frame scores and interference](validation.json) and [external checks](external.json).
