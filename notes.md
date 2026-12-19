# Breez session notes

Updated 19 December 2026. Santhosh is working on the computer vision tasks in `../plan.md`. The active checkout is Desktop/iqoo/Breez. The laptop also has a separate Documents/ChatGPT/iqoo folder used for earlier audio experiments.

## Standalone browser tester

Open `tools/shake/index.html` in Chrome or Edge for the two-hand tester with region fallback and video replay. Run `node tools/shake/test_shake.cjs`. The supplied 341-frame screen recording yielded 27 cycles with one landmark loss and no confirmed reacquisition. Live accuracy remains unverified. The recording is local only.

## ShakeLab native Android test app

Added standalone `ShakeLab/` (CameraX + MediaPipe `HandLandmarker` dual-hand empty-hand tracking + `PalmFlow` + `RegionMotion` recovery + `BlueDetector` asset).
- Run `.\gradlew.bat testDebugUnitTest --no-daemon` inside `ShakeLab/`: `TrackingTest` passed 9/9; `RegionMotionTest` passed 3/4 (`pixelReplay` skipped without `SHAKE_REPLAY` file).
- Physical device tests on `realme RMX5070` (Android 16) verified empty-hand shake counting at 1.7–4.0 Hz (~15–20 FPS) before `PalmFlow` / `RegionMotion` blur recovery; full Phase 4/5 re-test on phone with `PalmFlow`/`RegionMotion` remains pending.

## Camera breathing module (ShakeLab and browser, 19 Dec)

- Both analyzers now clear rate and adaptive cycle history after >800 ms without usable measurements or a tracking reset, preserving the session count. Regression covers 15/min, two seconds of invalid frames, then 20/min. Browser suite passed with `node tools/breathing/test_breathing.cjs`. No phone connected or real breathing video available.

- Code: `ShakeLab/src/main/java/local/shakelab/breathing/` (pure Kotlin + OpenCV; only `PoseSource` uses Android). It is hooked into `Camera.kt` on the same analyzer frames and switched on with "Breathing (camera, experimental)" in the UI (default off). Shake/hand code paths are unchanged apart from an optional `Reading.breathing` field.
- Pipeline: MediaPipe pose lite (bundled `pose_landmarker_lite.task`, ~5 Hz, person mask) → chest ROI → OpenCV LK with forward-backward check and background RANSAC camera compensation → hand/inhaler/face exclusion → 10 Hz band-pass (0.05–1 Hz) → velocity phase machine and drift-corrected cycle validation → median-period rate over 30 s. Missing motion is reported as "No detectable movement", never as a breath-hold.
- Deps: `org.opencv:opencv:4.9.0` (app), `org.openpnp:opencv:4.9.0-0` (tests only). APK ABIs limited to arm64-v8a + x86_64.
- Run `.\gradlew.bat testDebugUnitTest assembleDebug --offline` inside `ShakeLab/`. Results: BreathAnalyzerTest 5/5 and BreathingScenarioTest 16/16 (synthetic rendered frames, report in `build/reports/breathing/scenarios.md`); existing TrackingTest 9/9 and RegionMotionTest 3/4 with 1 skipped are unchanged.
- Synthetic results only (not people): normal, tremor, hand waving, deep breaths, 0.5 px shallow → counts match GT and 15.0 bpm; 15 s hold → 9/9 cycles, no cycle inside the hold, 100% "no movement"; plain shirt / dark / noisy → Uncertain, 0 false breaths; pans, sway and pose loss lose 2–4 cycles while Uncertain. Simulated inhaler sequence counted 6/8 (previous report 7/8) with 46% uncertain in the movement window. Phase label lag ~0.6–0.9 s.
- Not verified: any real person or phone. Device test procedure is in `ShakeLab/README.md`. The camera must see both shoulders (~50–80 cm); at the 15 cm inhaler distance the chest is not visible.

## Android WebView and earlier work

- Development branch `santhosh`, formerly `santhosh/dual-hand-shake`.
- `app/src/main/assets/shake/index.html` now tracks up to 2 hands (`numHands: 2`) with independent `MultiHandTracker` / `HandTrack` IDs (`H1`, `H2`, ...), handedness voting, velocity tracking, camera-motion subtraction, temporary disappearance recovery, ported `BlueInhalerDetector` (`tools/blue_inhaler.npy` weights), inhaler-to-hand association with hand-switching hysteresis, and live debug telemetry.
- `tools/vision.py` also configures `num_hands=2` on `HandLandmarkerOptions`.
- 18 Dec fixes to `index.html` (dual-hand counting):
  - Counting is no longer gated by the automatic blue-box detector. Previously one false blue box locked the shared counter onto one hand for the whole session. Only the "Require blue inhaler" toggle gates counting now.
  - `ShakeCounter` double-counted smooth shakes (the tail of the return stroke started a new cycle). It now counts once per cycle; the thresholds are unchanged.
  - Duplicate MediaPipe detections of one hand are dropped, and a blank frame forces re-detection so the second hand isn't starved.
  - Vertical identity-jump reset, plus per-hand history, prev/cur position, direction, displacement and lastShakeMs.
  - All hands draw green with their own skeleton and motion trail. Nothing is drawn between hands.
  - Fixed a startup crash: `handAssets.loader` is plain JS, not base64, so `atob` threw.
- Verified in headless Edge with the real model on a synthetic scene: two copies of the Commons "Left-palm.jpg" photo (CC BY-SA), mirrored, scripted through S1–S6. Both hands were tracked as stable H1/H2. Stationary and re-entry phases added 0. Each shaking phase incremented the shared counter. Headless fps was only 7–24.
- Not verified: real camera, closed fists with the real model (unit-tested only), the user's screenshot (not received), Android (no Gradle wrapper/installation here).
- 18 Dec, sensitivity work in `index.html`:
  - Added a per-hand `ShakeActivityDetector` (`SwingTracker` on palm-centre y and wrist y separately). It applies hysteresis to the raw signal and needs 3 consecutive reversals (4 when every swing is < 0.25 palm) inside a 1.6 s window. Each swing must be >= max(0.010, 0.08 palm, 3.5 x mean jitter capped at 0.3 palm) and <= 650 ms, at >= 0.6 palm/s; amplitudes within 0.3x of each other, durations within 4x. State holds 600 ms after the last valid reversal.
  - Shows `snap.shakingDetected` and per-track `shaking`; the page shows "Shaking Detected".
  - Counts reach the shared counter only while that hand is shaking (strokes from the previous 2 s are released when shaking is detected).
  - Counter: minStroke 55 -> 25 ms, return 0.7 -> 0.55, amplitude 0.28 palm (min 0.04) -> 0.2 palm (min 0.025), deadband 0.008 -> 0.004.
  - Vertical jump limit 1.5 -> 1.8 palm (min 0.26).
  - Detector survives gaps <= 700 ms.
  - Camera motion requires 60% of patches to agree and excludes the previous frame's hand boxes.
  - Frame loop uses requestVideoFrameCallback with a sanity-checked captureTime. Blue scan runs every 3rd frame unless strict.
- Verified: the unit suite, plus seeded sims with 0 false events in 720 s of jitter and 90–100% detection of 0.03-amplitude shakes. Real model in headless Edge at 13–15 fps detected 1.5/3/6/9 Hz, small and 0.5 s bursts, each on the correct hand. On battery the laptop dropped to 4 fps and the fake camera lagged up to 1 s, so the browser alternating-hand checks were only partly conclusive (the 4 fps simulation detects 100%).
- Not verified: a real webcam, Android.
- Run `node tools/test_shake.cjs` to verify all dual-hand tracking, shake-counting, handedness, reappearance, crossing, camera-motion, and inhaler-association unit/synthetic tests.
- Open `http://127.0.0.1:8765/index.html` (or `app/src/main/assets/shake/index.html`) in Chrome or Edge to test dual-hand and inhaler behavior live on camera. Android build/device verification remains pending (`compileSdk = 37` vs `android-37.1` Compose AAR metadata mismatch on Gradle `testDebugUnitTest`).
Browser file startup fixed by bundling pose-model.js (base64 of ShakeLab pose_landmarker_lite.task). Verified two local-file starts in headless Edge with synthetic Y4M camera at ~15 FPS. Real webcam unverified.
Browser acquisition only: 600 ms motion hold, 1 s warmup, faster noise adaptation before first valid sample. node tools/breathing/test_breathing.cjs passed. Clean simulated 10 Hz startup 4.9 to 1.5 s, recovery 6.1 to 1.8 s. Overlay-heavy screen replay still often uncertain. Raw webcam timing unverified.
Browser tilt update: shoulder-aligned chest mask and motion projection, 250 ms image smoothing, revised quality checks and specific status messages. node tools/breathing/test_breathing.cjs passed incl. -40/+25 degree tilt and posture-only checks. Edge test on manually cropped camera area of 082442 recording using live pose cadence classified 281/364 frames incl. pauses, 119/139 after 15s. No ground truth, overlays may cause false counts. No automatic replay crop or live webcam verification.
