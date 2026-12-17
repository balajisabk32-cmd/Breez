# Third-party software and models

Breez is Apache-2.0 (see `LICENSE`). It uses these third-party parts, unmodified:

| Part | Used for | Licence | Source |
|---|---|---|---|
| MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) | Face Landmarker runtime | Apache-2.0 | https://github.com/google-ai-edge/mediapipe |
| `face_landmarker.task` model (float16, in `app/src/main/assets/`) | 478 face landmarks + transformation matrix for head pitch | Apache-2.0 (MediaPipe model card) | https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/latest/face_landmarker.task |
| AndroidX: Jetpack Compose, Activity, Lifecycle, CameraX | UI, permissions, camera | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| kotlinx.serialization | JSON for check records | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization |
| JUnit 4 (tests only, not in the APK) | Unit tests | EPL-1.0 | https://junit.org/junit4/ |

Nothing else is copied into this repository. If a model or code from another project is added
(for example Breathing Classification V2), list it here with its licence before merging.
