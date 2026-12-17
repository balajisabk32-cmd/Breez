# Offline vision experiment

## Blue inhaler experiment, 17 Dec 2026

After setup below, choose the blue model for a blue device. The training
command is optional and replaces tools/blue_inhaler.npy.

```powershell
python tools/vision.py practice.mp4 hand_landmarker.task --blue-pmdi
python tools/train_blue.py "$HOME/Downloads/Inhaler Project.v2i.coco.zip"
```

The desktop detector returns one pmdi_candidate_xyxy rectangle or null.
It proposes blue regions and uses a linear SVM on colour and shape to reject
other objects, including spacers. Use --pmdi separately for white trainers.
Neither option validates technique or affects Android scoring.

RoboCanes v2 contains 140 train and 36 test images. No exact pixel duplicates
were found. Nine training images within five bits of a test image on a
64-bit difference hash were excluded. The remaining 131 training images
include 68 positives. Four folds on these images were used for parameter
selection. Similar settings and objects still recur across the split.

| Model on 36 test images | TP | TN | FP | FN | Presence accuracy | IoU ≥ 0.50 on 24 inhalers |
|---|---:|---:|---:|---:|---:|---:|
| Previous white trainer | 24 | 0 | 12 | 0 | 66.67% | 2/24 |
| Blue inhaler | 23 | 12 | 0 | 1 | 97.22% | 21/24 |

Presence counts any candidate. Localization requires the intersection of
predicted and labelled boxes to cover at least half their union. Blue model
median CPU time was 3.3–3.8 ms per image across two runs, detector only.

On prior footage the blue model found just 1/28 white CDC positives and
1/54 local dry-powder positives. It triggered on 2/15 local negatives and
10/169 ASL samples. These tabletop results cannot establish handheld accuracy.
Next evaluate independent handheld blue pMDI clips with real grip occlusion,
different lighting and blue lookalikes.

## Experimental inhaler candidates

After the setup below, run the lightweight detector with

```powershell
python tools/vision.py practice.mp4 hand_landmarker.task --pmdi
python tools/train_pmdi.py ../second.avi ../spacer.webm ../cdc.webm
```

The first command adds an optional pmdi_candidate_xyxy pixel rectangle
(left, top, right, bottom) or null. It never initializes the manual tracker
or changes scores. The second command retrains and overwrites tools/pmdi.npy
using the CDC sources below. Both paths run on desktop only.

The linear SVM uses OpenCV HOG features. Training used 44 marked mouth frames
and 42 spacer frames plus jitter, reflection and background crops from the
same frames. The detector favours a white trainer with warm colours nearby.
Lighting, skin tone, clothing, captions and different devices can affect it.

The distance clip used another presenter and was excluded from fitting.
Thresholds were tuned during development, including on the control videos.
These numbers are development checks, with approximate AI-reviewed labels.

| One sample per second | Result |
|---|---|
| CDC distance, seconds 11–55 | 27 TP, 17 TN, 0 FP, 1 FN for presence |
| Same clip, candidate contains marked centre | 24/28 positives, 85.7% |
| CDC ASL, no inhalers, 640×360 | 34/169 false positives |
| Local dry-powder demonstration | Fired on all 69 samples, including all 15 negatives |

For the distance clip, second 20 is cropped and ambiguous. It was counted
as positive and missed. Centre coverage is a coarse location check. It does
not measure box overlap. Two CPU runs produced identical weights with median
detector times of 14.8 and 21.4 ms, excluding video decoding and other models.
Keep this disabled for scoring until tested on new devices and backgrounds.

### Slower comparison

To run the optional [Grounding DINO Tiny ONNX](https://huggingface.co/onnx-community/grounding-dino-tiny-ONNX)
experiment on a local clip, use the following commands after the base setup.

```powershell
python -m pip install onnxruntime==1.32.0
curl.exe -fL https://huggingface.co/onnx-community/grounding-dino-tiny-ONNX/resolve/main/onnx/model_quantized.onnx -o dino.onnx
Get-FileHash dino.onnx
python tools/inhaler.py dino.onnx practice.mp4
```

SHA-256 70bf2d3310d1ae73769c96a71e00cbf2861eb33a1f4d97d84a108a7bf02c03c9.
This uses the fixed prompt “asthma inhaler.” and one highest-scoring box
per sampled second with a 0.25 cutoff. In 12 selected local video samples,
8/9 positive boxes reached 0.50 intersection over union against approximate
manual rectangles. All 3 negative samples triggered. Median CPU time was
24 seconds per sample. No local video or user annotations are included.

## Setup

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
