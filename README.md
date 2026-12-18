# Breez

**Prototype status** — Android uses simulated audio events until the detector is integrated.
See [offline camera experiments and measured results](tools/README.md) for the separate Python tests.

Breez is an Android app for practising inhaler (pMDI) technique. You put the phone on a stand about
15 cm from your face and take a practice puff with a trainer inhaler. The phone listens for the press and your
breath, watches your head angle, and then tells you the one thing to fix. It is a practice tool and
does not diagnose or treat anything.

Built for the iQOO Builders Cup 2026, Round 2.

## Privacy

- The app has **no internet permission**. The manifest removes `INTERNET` and `ACCESS_NETWORK_STATE`
  even if a library asks for them. You can check this with `aapt dump permissions app-release.apk`.
- Check audio and video are processed in memory and then discarded. A finished check keeps only its
  numbers, in `filesDir/checks/{timestamp}.json`.
- Recorder mode (a team tool for collecting training data) saves WAVs to the app's external files
  folder on the phone. Raw audio is never committed to this repo (`*.wav` is git-ignored).

## What it scores

Only these four steps. Every threshold is a **Breez design choice for practice, not a clinical limit**.

| Step | Rule |
|---|---|
| 1. Press came with the breath | press − inhale start between −200 ms and +500 ms. Below that is "early", above is "late" |
| 2. Breath in long enough | inhale end − inhale start ≥ 3 s |
| 3. Held the breath | next breath − inhale end ≥ 5 s |
| 4. Chin up | head pitch at the press is closer to your calibrated chin-up than to your neutral pitch, and at least 40% of the way there |

The app gives one fix, in this priority: step 1, then 4, then 3, then 2. This follows the CRITIKAL
study, which found that pressing out of time and not raising the chin were critical errors. If the
press is not heard, or no breath is heard, the app says so and stops.

## Architecture

```
mic (AudioRecord, 16 kHz mono PCM16) ──► InhalerDetector ──► events {actuation, inhale_start, inhale_end, next_breath}
                                                                      │
front camera (CameraX, ~12 fps) ──► MediaPipe Face Landmarker ──► head pitch at the press
                                                                      ▼
                                                     Rules (4 steps + one fix) ──► Result screen + FixSpeaker
                                                                      │
                                                         CheckStore (JSON) · PerfLog (CSV)
```

```
app/src/main/java/app/breez/
  audio/   Recorder, Wav (reader/writer), Beep, RecordingName, DetectorResult, InhalerDetector
  vision/  HeadPose (CameraX + Face Landmarker), Pitch (matrix → degrees, pure Kotlin)
  score/   Rules (the 4 steps), Fix (fix sentences)
  check/   CheckStore (JSON per check)
  speech/  FixSpeaker      perf/ PerfLog
  ui/      Home, Recorder, Replay, Calibrate, Check (+ result), History, Perf
```

The team screens (Recorder, Replay and Perf) can be shown or hidden with a long-press on the "Breez" title.

## Build

Requirements include JDK 17 and the Android SDK (platform 37). This checkout has no Gradle
wrapper. With a compatible Gradle installation, use the command line:

```
gradle testDebugUnitTest      # rule, pitch and WAV tests
gradle assembleDebug          # app/build/outputs/apk/debug/
gradle assembleRelease        # app/build/outputs/apk/release/
```

To sign a release build, create a keystore once, outside the repo:

```
keytool -genkeypair -v -keystore breez-release.jks -alias breez -keyalg RSA -keysize 2048 -validity 10000
```

Then add `keystore.properties` in the repo root (it is git-ignored):

```
storeFile=../breez-release.jks
storePassword=...
keyAlias=breez
keyPassword=...
```

Without that file, release builds are signed with the debug key.

## Status (17 Dec)

- `InhalerDetector` is a **stub** that returns fixed events. The app shows a red "test detector" banner until the real
  detector replaces it.
- `FixSpeaker` and `PerfLog` are stubs with the agreed signatures. The real modules are due 18 Dec.
- Hindi fix sentences (`res/values-hi/strings.xml`) are still to come.

## Licence

Apache-2.0. Third-party parts are listed in `THIRD_PARTY.md`.

## NITHIN branch audio work

The [standalone audio lab](android/README.md) includes the [signed debug APK](android/dist/InhalerEarLab.apk), streaming detector and USB test script. The team app in app/ remains unchanged. See the [vision handoff](plan.md), [clip classifier](ml/MODEL_CARD.md) and [streaming evaluation](ml/reports/continuous-stream-2018-02-06.json). Only 3 of 21 inhale starts were within 150 ms on the final held-out date. Smartphone accuracy at 15 cm is unverified. Use this for experimental sound detection only.
