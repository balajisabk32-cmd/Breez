# Balaji: the Android app

You own the app: recording, camera, scoring rules, all screens and the release APK. Nithin hands you the audio detector (`InhalerDetector.kt`). Santhosh hands you two small Kotlin modules, speech (`FixSpeaker.kt`) and performance logging (`PerfLog.kt`), plus the fix sentences and clips.

Deadline for Round 2: feature freeze **19 Dec 20:00**, signed APK on GitHub Releases **20 Dec by 10:00**. If a day slipped, keep the order and drop the items marked *stretch*.

---

## 0. Read this first: what NOT to build

- **No login, no backend, no cloud, no INTERNET permission.** A missing network permission is our strongest privacy proof, and judges can check it in the manifest.
- **No LLM until the golden path works end to end.** Fixed sentences + TTS + pre-recorded clips are the guaranteed output. Gemma is *stretch*, behind a flag.
- **No lip-seal, exhale or flow scoring.** We score only 4 things (section 4).
- **No fancy history or charts.** One list of past checks, from JSON files.
- **Recorder mode first.** Santhosh needs it on Day 1 to collect data. Without data there is no ML.

## 1. What you deliver (definition of done)

| # | Deliverable | Due |
|---|---|---|
| 1 | Repo skeleton + **Recorder mode** (WAV writer with the file-name form) installed on 2 phones | 17 Dec 21:00 |
| 2 | Replay harness: run the detector on a WAV from storage and show events | 18 Dec 10:00 |
| 3 | Camera + head pitch + calibration screen | 18 Dec 13:00 |
| 4 | Rule engine + JUnit tests | 18 Dec 17:00 |
| 5 | Check screen → result timeline → spoken fix (golden path) | 19 Dec 12:00 |
| 6 | Perf screen (reads Santhosh's `PerfLog`) + speech wired in | 19 Dec 16:00 |
| 7 | Signed release APK, tested on a clean phone in airplane mode | 20 Dec 10:00 |

## 2. Shared contract (same text in all three docs: do not change without telling the others)

**Audio format:** WAV, 16 kHz, mono, 16-bit PCM.

**File name:** `S{speaker:02d}_d{distance_cm}_{noise}_{condition}_r{rep:02d}.wav`
- noise: `quiet`, `fan`, `tv`, `street`
- condition: `ok`, `early`, `late`, `short`, `nohold`, `headdown`
- example: `S03_d15_fan_early_r07.wav`

**Detector output (from `InhalerDetector.detect(pcm, 16000)`):**
```json
{"events":[{"type":"actuation","t_ms":3120,"conf":0.93},{"type":"inhale_start","t_ms":3010,"conf":0.81},{"type":"inhale_end","t_ms":6200,"conf":0.77},{"type":"next_breath","t_ms":12400,"conf":0.6}],
 "noise_floor_db":-52.1,"breath_heard":true}
```
Missing events are left out. Until Nithin's port lands (19 Dec noon), use a stub that returns fixed events, so the UI work is not blocked.

**Raw audio never goes into the public repo.** Recordings are saved to the app's external files folder and copied off by USB; `*.wav` is in `.gitignore` except the 3 team-only test files.

## 3. Project setup

- Android Studio, Kotlin, Jetpack Compose, one module `app`, package `app.breez` (change it if you like, but keep one package).
- `minSdk 26`, `targetSdk` = latest stable.
- Dependencies, nothing more:
  - `androidx.camera:camera-camera2`, `camera-lifecycle`, `camera-view`
  - `com.google.mediapipe:tasks-vision` (Face Landmarker; model file `face_landmarker.task` in `assets/`)
  - `kotlinx-serialization-json`
  - *stretch:* `com.google.ai.edge.litertlm:litertlm-android` (Gemma)
  - only if Nithin's option B is chosen: `com.google.ai.edge.litert:litert`
  - only if Breathing Classification V2 wins: `com.microsoft.onnxruntime:onnxruntime-android`
- Permissions: `RECORD_AUDIO`, `CAMERA`. Nothing else.
- Repo layout:
```
app/src/main/java/app/breez/
  audio/   Recorder.kt, WavWriter.kt, InhalerDetector.kt (Nithin)
  vision/  HeadPose.kt
  score/   Rules.kt, Fix.kt
  ui/      HomeScreen, RecorderScreen, CalibrateScreen, CheckScreen, ResultScreen, HistoryScreen, PerfScreen
  speech/  FixSpeaker.kt (Santhosh)
  perf/    PerfLog.kt (Santhosh)
```
- Add `LICENSE` (Apache-2.0) and `THIRD_PARTY.md` (MediaPipe, models, anything copied) in the first commit. The event checks build timing and attribution.

## 4. What the app scores (only these four)

| Step | Input | Rule (design choice: label it as ours in the UI and README) |
|---|---|---|
| 1. Press came with the breath | actuation.t − inhale_start.t | OK if −200 ms ≤ diff ≤ +500 ms. Below → "early". Above → "late" |
| 2. Breath in long enough | inhale_end − inhale_start | OK if ≥ 3000 ms, else "short" |
| 3. Held the breath | next_breath − inhale_end | OK if ≥ 5000 ms, else "short hold". Unknown if either event is missing |
| 4. Chin up | head pitch at actuation vs calibration | OK if pitch is within the user's chin-up range (section 6), else "head down" |

If `actuation` is missing, show "I didn't hear the inhaler press" and stop. If `breath_heard` is false, show "I could not hear your breath. Move the phone closer and breathe in through your mouth."

**One fix only**, chosen by priority: 1 (early/late) → 4 (head down) → 3 (hold) → 2 (short). This order follows the CRITIKAL study, where pressing out of time and chin not raised were the critical errors.

## 5. Screens and flow

1. **Home:** "Check my puff", "History", "Recorder (team)", "Perf". The Recorder and Perf buttons can be hidden behind a long-press on the title for the demo.
2. **Recorder (Day 1):** fields for speaker, distance, noise and condition, plus a rep counter that auto-increments. A big Record button records until Stop (or 15 s) and saves `S03_d15_fan_early_r07.wav` to `getExternalFilesDir("recordings")`. It shows a live level meter. A 1 kHz beep at the start of each recording helps clap/beep sync with the reference phone.
3. **Calibrate (first run, 20 s):**
   - (a) Silence 3 s, which sets the noise floor.
   - (b) "Look straight": 2 s average pitch = neutral.
   - (c) "Chin slightly up as if using your inhaler": 2 s average = chin-up.
   - Store all three in SharedPreferences.
4. **Check:**
   - Phone on a stand facing you, about 15 cm away.
   - 3-2-1 countdown (keep still, measures noise).
   - Records 10 s of audio and runs the camera at 10–15 fps at the same time.
   - Shows a live waveform so the user sees it hearing.
   - Then releases the mic and camera immediately.
5. **Result:**
   - 4 rows, green/red, with the measured number (e.g. "pressed 0.9 s before breathing in").
   - The one fix is shown big and spoken.
   - "Try again" button.
   - Saved as JSON to `filesDir/checks/{timestamp}.json`.
6. **History:** a list of past checks, showing "steps OK out of 4" and the date.
7. **Perf:** the last 20 checks from the perf CSV (section 8).

## 6. Camera and head pitch (MediaPipe Face Landmarker)

- CameraX `ImageAnalysis`, front camera, about 480×640, `STRATEGY_KEEP_ONLY_LATEST`. Open it only during Calibrate and Check.
- Face Landmarker in `LIVE_STREAM` mode with `outputFacialTransformationMatrixes = true`.
- Pitch from the 4×4 transformation matrix: take the 3×3 rotation part and compute pitch (rotation about the x-axis). **Do not trust the sign or zero point.** Log raw pitch, and score relative to the user's own calibration:
  - chin-up OK if `pitch_at_actuation` is closer to `chinUp` than to `neutral`, and at least 40% of the way from neutral to chinUp.
  - This makes the sign and mirroring problems disappear.
- Store the pitch series with timestamps and take the value nearest `actuation.t_ms`.
- If there is no face in > 50% of frames: "I couldn't see your face; keep it in the circle". Step 4 = unknown, not failed.

## 7. Speech and performance: Santhosh builds these, you call them

- Speech: call `FixSpeaker.speak(fixId: String, lang: String)` from `speech/FixSpeaker.kt`. The `fixId` is one of `early, late, short, nohold, headdown, all_ok, no_breath, no_press`.
- Performance: call `PerfLog.record(checkMs, detectorMs, cameraFps)` from `perf/PerfLog.kt` when the result is shown. The PerfScreen reads `PerfLog.lastRows(20)`.
- Until Santhosh's files land (18 Dec, 21:00), keep two stubs with the same signatures: `speak` just logs; `record` does nothing.

## 9. Tests (required)

- `RulesTest.kt`: one test per row of the table in section 4, plus missing-event cases. These rules are the core logic, so they must be tested.
- `InhalerDetectorTest.kt`: Nithin writes it; keep it passing.
- A manual airplane-mode test on a phone that has never had the app: install the APK, calibrate, run 3 checks.

## 10. Day plan

**17 Dec (evening)**
- Repo, licence, `THIRD_PARTY.md`, project skeleton.
- Recorder screen + WAV writer.
- Install on Santhosh's phone and your own before 21:00.
- Then write the stub detector.

**18 Dec**
- 08:00–10:00: replay harness. Pick a WAV from storage, run the detector, and list the events on screen.
- 10:00–13:00: CameraX + Face Landmarker + Calibrate screen.
- 14:00–17:00: `Rules.kt` + `RulesTest.kt`.
- 17:00–21:00: Check and Result screens; call the `FixSpeaker` stub.
- 21:00–24:00: test on a second phone; fix crashes.

**19 Dec**
- 08:00–12:00: plug in Nithin's real `InhalerDetector.kt`; run the golden path 20 times; add error states.
- 12:00–16:00: swap in Santhosh's real `FixSpeaker` and `PerfLog`; Perf screen.
- 16:00–20:00: bug fixes only; signed release build.
- 20:00: **freeze**.

**20 Dec**
- 08:00–10:00: install on a clean phone, airplane mode, 3 checks. Upload `breez-v0.1.apk` to GitHub Releases.
- README technical sections: architecture, how to build, perf table.

## 11. Codex prompts you can paste

1. "Create an Android app (Kotlin, Compose, package app.breez, minSdk 26) with a RecorderScreen. It records mono 16 kHz PCM16 with AudioRecord into a WAV file named S{speaker}_d{distance}_{noise}_{condition}_r{rep}.wav in getExternalFilesDir("recordings"). Fields: speaker number, distance (15/30), noise (quiet/fan/tv/street), condition (ok/early/late/short/nohold/headdown), and a rep that auto-increments. It plays a 200 ms 1 kHz beep at the start and shows a live RMS meter. It auto-stops at 15 s. Request the RECORD_AUDIO permission at runtime. No INTERNET permission."
2. "Add `score/Rules.kt`: input = list of events {type, t_ms} + head pitch at actuation + calibration {neutral, chinUp}. Output = 4 step results (OK/BAD/UNKNOWN with the measured value) and one fix chosen by priority, exactly as in docs/team/02-balaji-android.md section 4. Add JUnit tests for every rule and for missing events."
3. "Add a CameraX ImageAnalysis front-camera pipeline with MediaPipe Face Landmarker in LIVE_STREAM mode and facial transformation matrix output. Compute pitch from the rotation matrix; expose a StateFlow of (timestamp_ms, pitch_deg, faceFound). Open the camera only while a Calibrate or Check screen is visible."
4. "Add a PerfScreen that shows median and max of each column from PerfLog.lastRows(20)."

Review each result against this doc. Codex will happily add internet permissions, analytics or extra libraries: delete them.
