# Inhaler Ear | Computer vision handoff

**Owner:** Computer vision developer
**Integrates with:** Nithin (audio) and Balaji (Android app and scoring)
**First milestone:** Run a camera-only Android demo offline, show positioning feedback, and export timestamped observations that the app can replay without a camera.

Start with **framing, tracking quality and relative head pitch**. These can work without an inhaler training dataset. Then add hand tracking and test whether the trainer is visible enough to track. Keep shake, press and mouth positioning experimental until measured. A missing camera result must never count as a technique error.

## 1. Agree on these interfaces before coding

| Owner | Responsibility |
|---|---|
| You | Camera analysis, calibration, overlays, visual observations, quality flags, replay fixtures, tests and performance measurements |
| Balaji | Android package and build settings, camera permission UI, shared session clock, capture start/stop, final screen, scoring, speech and audio-only fallback |
| Nithin | Audio capture timing, sound classification, onset detection, confidence and test fixtures |
| Together | Freeze the version 1 JSON below, test synchronization and decide which observations are reliable enough to display |

This folder currently has Python audio code and research notes. The Android paths below are proposed. Ask Balaji for the Android repository, package name, minimum SDK and integration branch. Until available, use a standalone Kotlin demo with a reusable Android library named `vision`. Keep Compose screens out of the library. Only one component should own the camera. Let the demo own it initially and attach the same analyzer to the app's CameraX pipeline later.

**Current audio dependency:** The [audio classifier](ml/MODEL_CARD.md) outputs one sound class per 0.5-second window. It has no precise onset API yet. Its [separate short-clip test](ml/reports/short_clips.csv) scored 971/2,000. Use mock timestamps for integration now. Never claim that a window's start or midpoint is the measured press time.

## 2. Build in this order

| Phase | Work | Exit test |
|---|---|---|
| 1 · Camera | Front camera preview, analyzer, framing guides and quality flags | Works offline, survives rotation and backgrounding, releases camera on stop |
| 2 · Face | Face landmarks, neutral calibration, relative pitch, confidence and overlay | Tilting up/down changes the sign correctly. Covering the face yields unknown |
| 3 · Integration | Implement the event contract, replay fixtures and audio-only fallback | Balaji can render sample events without a camera, microphone or model |
| 4 · Hands and trainer | Track the operating hand, localize the trainer and mouth area | Can distinguish tracked, lost and occluded regions in a debug overlay |
| 5 · Motion | Estimate trainer orientation, shake and possible press intervals | Distinguishes intended movements from hand-only motion in controlled tests |
| 6 · Joint tests | Compare clock alignment, audio alone and audio plus vision | Deliver measured results, failure examples, limitations and a reproducible build |

If time is short, finish phases 1–3 and publish a capability list. Leave incomplete detectors disabled. Never generate success events for unavailable features.

## 3. Camera pipeline

Use Kotlin, CameraX Preview and ImageAnalysis, and MediaPipe Tasks Vision. Bundle model assets locally. Pin tested library versions in Gradle. Document the model version, original URL, checksum and redistribution terms for every asset.

| Component | Starting choice | Required asset |
|---|---|---|
| Camera | CameraX camera-camera2, camera-lifecycle, camera-view | None |
| Face | MediaPipe Face Landmarker, LIVE_STREAM, transformation matrices enabled | face_landmarker.task |
| Hand | MediaPipe Hand Landmarker, LIVE_STREAM | hand_landmarker.task |
| Trainer | Manual region selection plus local feature tracking for a controlled demo | Optional custom detector later |
| Motion | Landmark trajectories first, OpenCV sparse optical flow if needed | No trained model required |

1. Start with a portrait, upright phone and front camera. Test 15 cm and 30 cm **from the microphone to the trainer** using a ruler. Log camera placement separately. Check focus, forehead/chin visibility, visible fingers and whether the trainer fits in frame. Do not infer centimetres from face size alone.
2. Request 640 × 480 analysis initially and aim for 10–15 analyzed frames/s. Record the actual size and rate. Increase resolution only if the relevant movement is too small to observe. Avoid requiring a fixed preview aspect ratio.
3. Use a background executor and `STRATEGY_KEEP_ONLY_LATEST`. Convert to the required input format, apply rotation once and retain a safe image copy for asynchronous inference. Close each ImageProxy in a finally block. Never read its buffers after closing it.
4. Analyze unmirrored, upright images. Mirror only the front-camera preview overlay. Map rotation, crop and scale to PreviewView. Test left and right edges with both hands.
5. Associate results with the original captured frame using its timestamp. MediaPipe may skip frames while busy. Track submitted and completed frames separately for each model. Discard stale callbacks after stop or session change. Never join face and hand results by callback order.
6. Stop analysis and release resources on background, permission loss or session end. If overloaded, reduce hand/object inference first. The audio pipeline must continue without camera access.

## 4. Implement each visual observation

### A. Framing and tracking quality · required

- Guide one person into frame. If checking for multiple faces, configure detection for at least two. Avoid switching to a bystander. If only one face can be detected, document that limitation.
- Check brightness, blur, sufficient face size, cropped regions and tracking stability. Use region-specific flags. An obscured mouth need not invalidate reliable upper-face tracking.
- Show a single actionable prompt such as “Move back slightly so your face fits” or “Improve lighting.” If the phone moves after calibration, ask for a new baseline.
- Treat 15 cm as a target to test. When it crops the face, record that failure and allow audio-only use. A wider camera test at 30 cm is a different condition.

### B. Head pitch · required

1. Ask the person to look straight ahead with the phone stationary. Collect about one second of stable, high-quality face results and take the median neutral pitch. Restart on tracking loss or movement.
2. Extract the rotation block of the facial transformation matrix. Check matrix storage order and coordinate conventions in the version used. Remove scale before converting rotation to angles. Verify the sign experimentally. Define chin up as positive.
3. Subtract the neutral baseline and use a short time-based median filter. Log raw and smoothed values in debug mode. Report relative degrees with the source frame time. Gate results on face quality, extreme yaw and occlusion.
4. Measure the median around a press only if there are enough valid frames. Keep the numeric measurement separate from any clinical judgement. A phone-relative angle cannot establish correct technique.

### C. Hands and finger movement · experimental

- Track thumb tip (4), index tip (8), index joints (5–7) and wrist (0). Support either hand and other pressing fingers. Associate hands by position and proximity to the trainer across frames.
- Normalize displacements by visible trainer width or stable palm size. Mark the result unknown when the hand is cropped, landmarks jump or fingers overlap.
- A hand approaching the face is a positioning cue. Finger motion by itself cannot prove canister depression or drug release.

### D. Trainer localization and orientation · experimental

- Start with a non-medicated practice trainer or inert prop. Let the demo operator select the body region and, when visible, the canister top and mouthpiece. Track those regions separately. Label the mode **manual initialization**.
- Track local features between frames. Reject poor matches, lost points and sudden scale changes. Require reacquisition after loss. A generic hand detector cannot identify an inhaler.
- Estimate **2D image-plane tilt** from the trainer's long axis relative to vertical in the upright frame. Phone tilt and out-of-plane motion affect this value. Suppress it if the axis is not visible.
- If automatic localization is required later, obtain permitted annotated images for the body, top and mouthpiece across devices, lighting, hands and occlusions. Include lookalike objects. Split by person and recording session before extracting frames. Evaluate localization and false positives before enabling a custom mobile detector.
- The RDA and DEMAND datasets are audio only. They provide no visual training examples. Without suitable images, retain manual tracking and state its limitations.

### E. Mouthpiece proximity · experimental

Estimate mouth centre and width from visible lip landmarks. Compare the mouthpiece tip to the mouth centre using normalized image distance. Report near, far or unknown. Disable the estimate when the lips or tip are hidden. Two-dimensional overlap cannot establish contact, an airtight lip seal, inhalation or exhalation.

### F. Shaking · experimental

Track trainer centre relative to the face or stationary scene. Remove slow approach motion. Look for repeated direction reversals with sufficient displacement over a short interval. Normalize by trainer size and use actual timestamps. Reject single reaches, camera movement and waving an empty hand. Emit a motion interval. Avoid judging whether a specific medication needs shaking or whether shaking was adequate.

### G. Candidate press · experimental

Track the canister top relative to the fixed plastic body along its axis. Look for downward travel followed by a return. Finger displacement may support the estimate. Reject whole-object movement without relative travel. If the top is invisible or movement is smaller than tracking jitter, report unknown.

Return the interval between the last clear pre-motion frame and first clear depression frame. At 10–15 fps, nominal frame spacing is about 67–100 ms and dropped frames widen it. Report the actual interval. Do not invent millisecond precision. Keep a visible press separate from acoustic actuation.

**Outside the vision module:** Airflow, inhale onset, exhale direction, breath holding, medication delivery and lung deposition. Neither mouth opening nor stillness can verify these. Do not prompt extra medication use to repeat a demo.

## 5. Integration contract v1

Use a shared session ID and integer milliseconds relative to the **same capture origin**. No wall-clock time. Proposed interface for the reusable library:

```kotlin
interface VisionAnalyzer {
    fun start(sessionId: String, sessionStartNs: Long)
    fun analyze(frame: ImageProxy)
    fun stop(): VisionSummary
    fun close()
}
```

Pass a callback or Flow of observations to the host for live prompts. The analyzer owns closing every frame handed to it. Start a new session after interruptions. Keep face/hand landmarks private to the library. Send only derived observations and status.

### Clock alignment

- Balaji supplies the capture origin and clock domain. If using elapsedRealtimeNanos, check the camera's SENSOR_INFO_TIMESTAMP_SOURCE and use a matching audio timestamp timebase. Nithin maps audio sample positions to that origin, including any pre-roll or trimmed countdown.
- Verify that camera timestamps are comparable before subtracting the origin. For unknown clock domains, measure an offset and residual error with a visible, audible clap or prop tap at the start and end of a test recording. Account for drift. If alignment cannot be verified, set `sync_valid=false` and disable timing fusion.
- Keep frame capture time separate from inference completion time. Convert to strictly increasing MediaPipe task timestamps while retaining the mapping to original capture times. Keep acquisition gaps visible.

### Example payload · simulated values only

```json
{
  "schema_version": 1,
  "session_id": "fixture-01",
  "source": "vision",
  "status": "ok",
  "sync_valid": true,
  "sync_error_ms": 28,
  "events": [
    {"type":"shake_motion","t_ms":950,"start_ms":400,"end_ms":1500,"quality":"good"},
    {"type":"head_pitch","t_ms":3000,"value":7.2,"unit":"deg","quality":"good"},
    {"type":"press_candidate","t_ms":3120,"start_ms":3080,"end_ms":3160,"quality":"good"}
  ],
  "unavailable": [
    {"type":"mouthpiece_near","reason":"occluded"},
    {"type":"trainer_tilt","reason":"tracking_lost"}
  ],
  "metrics": {"frames_submitted":120,"face_results":110,"hand_results":78}
}
```

- Status values are `ok`, `camera_denied`, `camera_unavailable`, `model_error` and `interrupted`. Return an empty event list on total failure. Missing observations mean unknown. Never substitute zero degrees, a negative label or a passing score.
- For time intervals, `t_ms` is the midpoint for display. Use start and end for matching. Sort serialized events by capture time. Use `quality` values good or limited. These are tracking flags, not calibrated probabilities.
- Additional event types are `trainer_tilt` in degrees, `mouthpiece_near` with a boolean value, and `hand_near_trainer` with a boolean value. If a signal is unavailable, include a reason instead of a fabricated value. Log calibration and threshold configuration versions in test reports.

### Fusion rules for Balaji and Nithin

| Situation | Expected app behavior |
|---|---|
| Audio actuation timestamp falls within the visual press interval expanded by measured clock and audio uncertainty | Associate as one event. Retain both sources and the original timestamps |
| Audio works, camera denied or obscured | Continue audio-only. Mark visual fields unavailable |
| Visible press motion, uncertain audio | Display possible press motion only. Leave actuation and coordination unconfirmed |
| Unverified clock, multiple matches or conflicting cues | Keep streams separate and flag ambiguity. Never average mismatched times |
| Breath audio missing | Leave coordination unknown. Camera cannot supply inhale onset |
| Head pitch available | Summarize valid frames near the matched event. Keep head pose independent of the breath result |

Match one-to-one and preserve unmatched events. First use simulated audio events with known times. Replace them when Nithin supplies an onset detector. The app computes press time minus inhale onset only when both estimates are supported. Do not combine uncalibrated model scores into a percentage.

## 6. Testing and delivery

Build unit tests with synthetic landmark trajectories and fake timestamps first. Add real-camera tests with a consenting team member and an inert prop when available. Never require a medicated puff. Keep raw frames in memory by default. Exclude identifiable recordings, biometric landmarks, credentials and private data from Git. Use synthetic JSON fixtures for shared tests.

| Test | What to verify |
|---|---|
| Neutral, chin up/down, phone rotation and mirroring | Sign and scale, drift, recalibration and overlay alignment |
| Left/right hand, partial face, covered mouth, poor light, blur | Each affected observation becomes unavailable without stale results |
| Empty hand, cup, phone movement, trainer lifted without pressing | Count false shake and press candidates |
| Visible motion, occluded press and repeated presses | Compare interval and count to independently reviewed reference frames |
| 15 cm and 30 cm, portrait and landscape | Record usable framing rate, focus and tracking coverage separately |
| Camera denied, airplane mode, background/resume and repeated start/stop | No crash, no leaked camera, no results crossing sessions |
| Dropped frames, late callbacks, clock offset, conflicting audio | Reject stale frames and unresolved matches. Audio remains usable |
| Audio and camera running together | Measure actual fps, end-to-end latency, memory and audio gaps on the target phone |

Report test counts, device, distance, lighting and unavailable rate. For pitch report signed error and median absolute error only with an independent angle reference. For motion and press report precision, recall and timing error against reviewed events. For synchronization report median and p90 absolute offset. For fusion compare audio-only versus combined results on the same attempts, including abstentions and false positives. Mark untested capabilities explicitly.

### Handoff checklist

- [ ] Buildable Kotlin library and demo with setup instructions, tested Android versions and reproducible Gradle command.
- [ ] Camera overlay for framing, head pitch, landmarks and optional trainer tracking. Show debug flags separately from user feedback.
- [ ] Model assets or download instructions with versions, checksums and licences in THIRD_PARTY.md.
- [ ] JSON serializer and parser tests. Provide paired audio/vision fixtures for aligned, conflicting, missing breath, camera denied, tracking lost and unsynchronized cases, plus expected fusion decisions.
- [ ] Unit tests for pitch sign, duplicate events, dropped frames, invalid timing and session reset.
- [ ] Device report with runtime, quality metrics, representative failures and features enabled by default.
- [ ] Short offline demo showing a successful observation and an honest unavailable state.
- [ ] Joint integration test with Nithin and Balaji. Audio must continue when the camera is turned off.

## Official implementation references

- [CameraX image analysis and frame handling](https://developer.android.com/media/camera/camerax/analyze)
- [MediaPipe Face Landmarker for Android](https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker/android)
- [MediaPipe Hand Landmarker for Android](https://ai.google.dev/edge/mediapipe/solutions/vision/hand_landmarker/android)
- [MediaPipe Object Detector for Android](https://ai.google.dev/edge/mediapipe/solutions/vision/object_detector/android)
- [Android camera timestamp source](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SENSOR_INFO_TIMESTAMP_SOURCE)
- [Android AudioTimestamp](https://developer.android.com/reference/android/media/AudioTimestamp)
