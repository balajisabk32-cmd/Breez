# Shake Lab

This standalone Kotlin and Compose debug app uses the front camera. Its application ID is `local.shakelab`. It runs locally and keeps the latest 100 log entries in memory. Camera permission is the only permission requested by the app code.

## Build and install

1. In Android Studio choose File → Open and select the ShakeLab folder containing settings.gradle.kts. Use JDK 21 for Gradle and let Gradle sync. This project uses the root application module. SDK Manager needs Android SDK Platform 37.1 and Platform Tools. The test app requires Android 9 (API 28) or newer.
2. On the phone, open Settings → About phone. Tap Build number seven times (sometimes under Software information). Open Developer options and enable USB debugging. Connect with a data cable, unlock the phone and approve the computer's RSA fingerprint. Select the phone in Android Studio and press Run.
3. Alternatively run the following in PowerShell from ShakeLab. Select the physical phone's serial from the devices list, especially if an emulator is also connected.

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest assembleDebug
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb devices
& $adb -s PHONE_SERIAL install -r .\build\outputs\apk\debug\ShakeLab-debug.apk
& $adb -s PHONE_SERIAL shell am start -n local.shakelab/.MainActivity
```

4. Open Shake Lab, tap Start Camera and select While using the app. If denied, open Settings → Apps → Shake Lab → Permissions → Camera. Stop Camera releases the camera. Reset clears the log, count and unfinished strokes. Starting a session also clears the previous results.

## Test procedure

Keep the phone steady in good light. Face the front camera. Use a blue practice inhaler with the blue body visible. The mirrored preview shows cyan hand boxes, a yellow object box, and a green holder with a direction arrow. Hand labels are MediaPipe estimates. The SVM score is a raw classifier margin, not a probability. The match number is a geometric proximity score. The detector uses Breez's blue model and a Kotlin implementation of the blue region and 6×6 BGR feature extraction. Different crops, hand occlusion, non-blue devices, blue clothing or similar objects can affect results.

- Left hand — Reset. Hold the trainer in your left hand, wait for the holder label and make five full vertical cycles. The first two cycles appear together after repetition is established.
- Right hand — repeat using the right hand. Compare the label and count.
- Both visible — keep the trainer still while shaking the empty hand. Expect zero. Shake the holder and expect counts. Pass the trainer across and wait for three clear matches before starting again. Check the log for changes of holder.
- Empty hands — remove the trainer and shake both hands for ten seconds. Expect a missing-device warning and zero. Repeat beside a stationary blue object.
- Fast motion — repeat five cycles at a comfortable speed and five faster. Record misses, exposure blur and tracking losses. A gap over 300 ms, an ambiguous grip or missing object clears the unfinished sequence. Test differently lit rooms and distances separately.

## Collect measurements

Note the device, lighting, distance, hand, actual full cycles, displayed count, misses and extra counts for each trial. Take a screenshot of the log before resetting. It records state changes and periodic samples including wall time, hands, SVM margin, association score, signed vertical speed in palm lengths per second, frequency and decisions. Positive speed is downward.

After warmup, sample the displayed FPS and milliseconds per frame once per second for 30 seconds. Average the samples and record the lowest FPS. FPS is smoothed processed-frame throughput. Frame time covers conversion, hand inference, blue detection and tracking, excluding UI rendering. CameraX keeps only the latest frame. Compare correct cycles divided by actual cycles for recall, correct cycles divided by all counted cycles for precision, and correct holder labels divided by labelled observations for association accuracy. Report empty-hand false counts separately.

## Sources

The hand model is the MediaPipe hand_landmarker float16 v1 task (SHA-256 FBC2A30080C3C557093B5DDFC334698132EB341044CCEE322CCF8BCF3607CDE1). The blue_inhaler.npy weights and cycle logic originate in Breez. Its blue SVM was trained on RoboCanes [Inhaler Project Dataset](https://universe.roboflow.com/robocanes/inhaler-project), COCO v2, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Only the trained coefficients are packaged. The app measures visible motion and has no clinical technique scoring.

## Camera breathing (experimental)

Turn on **Breathing (camera, experimental)** before or during a session. The module uses the same CameraX frames as the shake tracker; it does not open a second camera. Hand tracking and shake counting keep working with the switch on or off.

What it does, per frame (code in `src/main/java/local/shakelab/breathing/`):

1. **Chest ROI** — MediaPipe Pose Landmarker lite (bundled, CPU, about 5 Hz) gives the shoulders (11, 12), hips (23, 24) when visible, the face points, and a person mask. The ROI runs from just above the shoulder line to about half the torso length (1.1 shoulder widths when hips are out of frame).
2. **Optical flow** — OpenCV pyramidal Lucas-Kanade with a forward-backward check tracks up to 80 corners inside the ROI. Corners are seeded only on the person (the mask is eroded by half an LK window), never inside hand, fist-region, inhaler or face boxes.
3. **Compensation** — a RANSAC similarity transform fitted to background corners removes camera motion. Landmark jitter is handled by smoothing the pose ROI and re-anchoring only beyond a deadband; the waveform comes from flow, not landmarks. MAD outlier rejection drops corners that move unlike the chest, such as an undetected hand. Fast body or camera motion makes the output Uncertain and restarts the filters afterwards.
4. **Signal** — the mean vertical motion is integrated in thousandths of shoulder width (mSW), resampled to 10 Hz, smoothed, and band-passed (0.05–1.0 Hz by default, `BreathingConfig`).
5. **Phases** — a velocity state machine with adaptive thresholds (noise-based, absolute and relative to recent breaths) and a 200 ms debounce reports Inhalation, Exhalation, Pause, No detectable movement (after 5 s still), Uncertain or Acquiring.
6. **Cycles and rate** — a hysteresis extremum detector finds trough → peak → trough. A cycle counts only if its durations are plausible, its drift-corrected amplitude exceeds the adaptive threshold, and at most 20% of its samples are unreliable. The rate is the median period of validated cycles in a 30 s window and stays blank until there are two.
7. **Reacquisition** — without a pose, the ROI follows the flow for 2 s and is then dropped until the shoulders are found again.

The screen shows the magenta chest ROI, the waveform (shaded where unreliable), phase, breath count, rate, signal quality (a heuristic product of tracking, lighting, occlusion, motion, pose and signal-to-noise terms; not a probability), point counts and timings.

**"No detectable movement" is not a confirmed breath-hold.** It is shown only when tracking is good enough that a small breath would have been visible; otherwise the module answers Uncertain.

For fusion with the microphone detector later, `BreathingDetector.update()` returns `BreathingObservation.events` (inhale/exhale onsets, cycles, no-movement, uncertain, reacquired) stamped with the camera capture time. Onset times are moved back by the estimated filter delay (`BreathAnalyzer.filterDelayMs`, about 0.4 s). The live label itself lags the real motion by about 0.6–0.9 s.

### Test it

Unit and scenario tests (desktop JVM, real OpenCV via OpenPnP, no phone needed):

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest --no-daemon
type build\reports\breathing\scenarios.md
```

`BreathingScenarioTest` renders textured-torso frames whose texture is warped by a scripted breathing waveform. It adds sensor noise, frame jitter and drops, 2 px pose-landmark jitter, and the scripted hands, inhaler, camera motion, sway, pose loss and lighting. The detector sees only pixels and noisy landmarks; ground truth comes from the script. These scenes are not people. The results do not establish accuracy on real users.

On a phone, with the stand about 50–80 cm away so that both shoulders and the upper chest are in frame (the usual 15 cm inhaler distance shows only the face), record for each trial: true breaths counted by an observer, displayed count, rate, phases, Uncertain periods and FPS.

- Normal breathing for 60 s, then 60 s while counting breaths aloud in your head.
- Three deep inhalations and slow exhalations.
- Breath-hold for 10–15 s. Expect Pause, then No detectable movement, never "breath-hold".
- Wave a hand in front of the lower chest while breathing normally.
- Inhaler practice with a trainer: shake, bring it to the mouth, inhale, hold, exhale.
- Move or tap the phone and lean or shift in the chair. Expect Uncertain, then recovery.
- Leave the frame for 5 s and come back. Expect Reacquiring, then a new waveform.
- Dim the room. Expect Uncertain ("Too dark" or "Low signal quality").

Note the device, distance, lighting and clothing. Plain, untextured clothing gives few trackable corners and usually yields Uncertain.
