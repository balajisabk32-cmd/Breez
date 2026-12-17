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

Output is local JSON Lines. Keep clips and landmark data private. Pitch is raw and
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
