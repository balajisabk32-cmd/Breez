# Third-party software and models

Breez is Apache-2.0 (see `LICENSE`). It uses these third-party parts, unmodified:

| Part | Used for | Licence | Source |
|---|---|---|---|
| MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) | Face Landmarker runtime | Apache-2.0 | https://github.com/google-ai-edge/mediapipe |
| `face_landmarker.task` (bundled) | Face landmarks and head pitch | Apache-2.0 per [FaceMesh V2](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20MediaPipe%20Face%20Mesh%20V2.pdf) | [Google float16 v1](https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task) |
| `hand_landmarker.task` (desktop only, downloaded separately) | Hand landmarks | Apache-2.0 per [Hand Tracking](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20Hand%20Tracking%20%28Lite_Full%29%20with%20Fairness%20Oct%202021.pdf) | [Google float16 v1](https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task) |
| AndroidX: Jetpack Compose, Activity, Lifecycle, CameraX | UI, permissions, camera | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| kotlinx.serialization | JSON for check records | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization |
| JUnit 4 (tests only, not in the APK) | Unit tests | EPL-1.0 | https://junit.org/junit4/ |

Both local files matched the Google downloads by SHA-256 on 17 Dec 2026.
Face SHA-256 is `64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff`.
See tools/README.md for the hand digest and desktop dependencies.

Desktop face fallback uses [YuNet 2023mar](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet)
from OpenCV Zoo, distributed unmodified as tools/yunet.onnx under the
[MIT licence](tools/YUNET-LICENSE). SHA-256
`8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4`.

The optional [Grounding DINO Tiny ONNX model](https://huggingface.co/onnx-community/grounding-dino-tiny-ONNX)
is listed as Apache-2.0 and downloaded separately. The bundled pmdi.npy
contains Breez linear SVM coefficients trained on two CDC demonstrations
listed in tools/README.md. Neither detector is bundled in Android.

The desktop blue inhaler SVM was trained on RoboCanes,
[Inhaler Project Dataset](https://universe.roboflow.com/robocanes/inhaler-project),
Roboflow Universe, March 2025, COCO v2 export accessed 17 Dec 2026,
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Training filtered near duplicates, sampled regions, resized and reflected
features and fitted new coefficients. Only coefficients are included.
Export SHA-256 `b0791f53b7f86a1659444ad8eab4b1b492a3b947ad6d68331caea9ed8fb63b2e`.

## Audio lab

The bundled Extra Trees models were trained with scikit-learn on the Respiratory and Drug Actuation dataset by Nousias et al. (2022), [DOI 10.21227/g84h-ma24](https://doi.org/10.21227/g84h-ma24). See [dataset notes](ml/DATASETS.md) for provenance. The repository excludes raw audio. Python training and evaluation use NumPy, SciPy, scikit-learn and joblib. Audio augmentation uses the [DEMAND kitchen recording](https://zenodo.org/records/1227121).

## Hand shake test

The Hand shake test bundles the Google MediaPipe Hand Landmarker float16 v1
model and the Tasks Vision 0.10.22-rc.20250304 JavaScript and SIMD WebAssembly
runtime. The assets are packaged as browser scripts for offline use.
[Model](https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task)
and [runtime](https://www.npmjs.com/package/@mediapipe/tasks-vision/v/0.10.22-rc.20250304).
