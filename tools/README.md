# Offline vision experiment

Python 3.12 on Windows. From the repository root in an activated virtual environment, run

```powershell
python -m pip install mediapipe==1.4.0 opencv-contrib-python==5.1.0.95 numpy==2.5.5
curl.exe -fL https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task -o hand_landmarker.task
Get-FileHash hand_landmarker.task
python tools/test_vision.py -v
python tools/vision.py practice.mp4 hand_landmarker.task --axis 200 125 200 205
```

Hand model SHA256: FBC2A30080C3C557093B5DDFC334698132EB341044CCEE322CCF8BCF3607CDE1.
Use a constant-frame-rate clip with a stationary camera, visible textured background
and a practice trainer. Replace the example axis with top x/y then base x/y pixels
in the first decoded frame. Omit the axis for face and hand inference alone.
Any selected textured object can be tracked. This does not identify an inhaler.

Output is local JSON Lines. When MediaPipe returns no face, the desktop tool
runs the bundled YuNet detector at 0.80 confidence. The face_source field
identifies the detector, or is null if neither returned a face. A YuNet box
provides no pitch. Keep clips and landmark data private. Pitch is raw and
uncalibrated. Tilt is signed relative to image vertical. Null means unknown.
Tracking loss invalidates the motion summary. Restart with a new selection.
Two alternating vertical movements of at least 15% of initial axis length,
each lasting 0.08–0.6 seconds, count as one candidate cycle. Duration sums complete
cycles. These thresholds are experimental. Camera motion, occlusion and drift can
produce mistakes. The Android app does not use these results for scoring.

## Desktop checks, 17 Dec 2026

All six synthetic tests passed. The 0–30 degree rotation sweep had a maximum
absolute error of 0.23 degrees on the development fixture. A 49-frame MJPEG
replay at 24 fps produced 4 of 4 cycles in 2.0 s. A stationary target gave zero.
Target loss and a six-pixel camera shift returned unknown. Invalid axes were rejected.

The bundled face model found one face in [portrait.jpg](https://storage.googleapis.com/mediapipe-assets/portrait.jpg)
and none in a black frame. The hand model found one hand in
[pointing_up.jpg](https://storage.googleapis.com/mediapipe-assets/pointing_up.jpg)
but missed the hand holding an inhaler in the local NIAID deck photo at both
3264×2448 and 440×330. These are smoke tests. No grip or technique accuracy
can be inferred. Next test on labeled trainer recordings from both hands with
stationary, hand-only and camera-motion controls.

## CDC video checks, 17 Dec 2026

Sampled decoded frame indices round(second × fps) from zero using landmarks()
in image mode. Counts show model outputs, without ground-truth labels.

| CDC clip on Wikimedia Commons (US public domain) | Samples | Exactly one face | Hand present | Both |
|---|---:|---:|---:|---:|
| [One to two inches from mouth](https://commons.wikimedia.org/wiki/File:Using_a_metered_dose_inhaler_one_to_two_inches_from_mouth.webm) | 71 | 34 | 17 | 6 |
| [Correct way to use inhaler](https://commons.wikimedia.org/wiki/File:Correct_way_to_use_inhaler.ogv) | 53 | 36 | 46 | 34 |

OpenCV decoded 2,122 WebM frames and 1,538 frames from the second clip
after FFmpeg MJPEG conversion (-q:v 2). Counts cover decoded frames only.
No footage was committed. No training, grip, actuation or shake scoring was performed.

## Face detection update, 17 Dec 2026

Desktop replay now uses MediaPipe with a YuNet fallback. Both algorithms
and thresholds were compared on these same samples. These results describe
development data only. Android still uses MediaPipe alone.

| Clip | MediaPipe correct | With fallback | Accuracy with fallback |
|---|---:|---:|---:|
| Distance | 54/71 | 71/71 | 100% |
| Mouth | 40/53 | 53/53 | 100% |
| Spacer | 20/70 | 69/70 | 98.57% |
| Total | 114/194 | 193/194 | 99.48% |

158 true positives, 35 true negatives, zero false positives and one missed
single-face decision. Precision 100%, recall 99.37%, F1 99.68%.
All 79 recovered crops visually contained a face. At spacer second 37,
a crossfade produced multiple boxes. The evaluator requires exactly one.
The CSV records the detector even for multiple boxes. The fallback does
not improve landmark or pitch coverage. Hand predictions were unchanged.

## Unseen video checks, 17 Dec 2026

Used desktop commit cc488e7 unchanged. One AI reviewer labelled one frame
per second before inference. Face present means one recognizable face,
including partially covered faces. A cropped chin or back of a head alone
counts as absent. Repeated frames from a clip are correlated.

| Video | MediaPipe correct | With fallback | TP | TN | FP | FN |
|---|---:|---:|---:|---:|---:|---:|
| Local inhaler demonstration, 360×640 | 54/69 | 69/69 | 41 | 28 | 0 | 0 |
| [CDC ASL demonstration](https://commons.wikimedia.org/wiki/File:ASL_Video_Series-_Use_of_Cloth_Face_Coverings_to_Help_Slow_the_Spread_of_COVID-19.webm), resized to 640×360 with INTER_AREA | 27/169 | 164/169 | 143 | 21 | 2 | 3 |

All 15 additional local detections were visually checked. Only aggregate
results are included for that video. The [ASL results](asl_holdout.csv)
include false positives during hands-only shots at 128 and 132 seconds
and misses during mask placement at 139–141 seconds. These checks measure
single-face presence only. YuNet cannot supply missing pitch.

## Original MediaPipe presence baseline, 17 Dec 2026

I visually reviewed one sample per second from the two clips above and a third
[CDC spacer demonstration](https://commons.wikimedia.org/wiki/File:Using_a_metered_dose_inhaler_with_a_spacer.webm).
The first two clips had prior prediction results. I labelled the spacer clip before
running inference. These are single-reviewer AI labels with no independent human
verification. Repeated scenes and presenters limit generalization.

| Samples | Target | Correct | Accuracy | Precision | Recall | F1 |
|---|---|---:|---:|---:|---:|---:|
| Original | Face | 94/124 | 75.81% | 100% | 70.00% | 82.35% |
| Original | Hand | 105/124 | 84.68% | 100% | 76.83% | 86.90% |
| Spacer | Face | 20/70 | 28.57% | 100% | 15.25% | 26.47% |
| Spacer | Hand | 66/70 | 94.29% | 100% | 92.86% | 96.30% |
| All | Face | 114/194 | 58.76% | 100% | 49.69% | 66.39% |
| All | Hand | 171/194 | 88.14% | 100% | 83.33% | 90.91% |

Labels count a recognizable face (including profile) or at least one visible
hand, including blurred or partially covered hands and title photos.
Predictions use exactly one detected face or any detected hand. No localization
check was made. There were only 35 face-negative and 56 hand-negative samples.
Excluding title and closing sequences (keeping seconds 11–55, 6–52 and 13–63
respectively), accuracy was 79/143 for faces and 121/143 for hands.
On the spacer clip 50 of 59 visible faces were missed. Keep missing pitch
unknown and test frontal phone recordings separately. This measures desktop
presence only, without testing angle, grip or technique correctness.

Inspect [labels and current predictions](presence.csv). To reproduce the updated evaluation, download the three
originals in order as cdc.webm, cdc.ogv and spacer.webm outside the repo.
Run from the repo root with the environment above, adjusting paths as needed.

```powershell
ffmpeg -i ../cdc.ogv -an -c:v mjpeg -q:v 2 ../second.avi
python tools/evaluate.py hand_landmarker.task ../cdc.webm ../second.avi ../spacer.webm | Set-Content -Encoding ascii ../results.csv
```

The script writes metrics to stderr. Decoder versions can shift sample alignment.
Verify the decoded frame indices against the CSV before comparing runs.
