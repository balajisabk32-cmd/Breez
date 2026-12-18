# Inhaler Ear Lab

Standalone Android audio test app, Kotlin-compatible Java library and a desktop replay runner. Uses the bundled stream.bin locally with no network permission. The separate camera module can reuse the detector. No clinical decisions or dose instructions are implemented.

## Quick test

With one authorized USB phone connected, run `./android/test-phone.ps1` in PowerShell from the workspace root. It installs the debug APK, runs synthetic replay and checks the output. After the manual microphone test below, run `./android/test-phone.ps1 -CheckMicrophone` to check that a full 15 seconds of nonzero input were processed. Both commands save only summary data to ml/reports. They do not start the microphone.

1. Install the [debug APK](dist/InhalerEarLab.apk) on an Android 8 or newer test phone. Open **Inhaler Ear Lab**.
2. **Run synthetic replay** requires no microphone. A click and a tone test processing, not inhaler accuracy. The expected input length is 64,000 samples.
3. For a microphone check, tap **Start microphone test**, allow foreground microphone use, then tap Start again. The app stops at 15 seconds, on Stop, or when backgrounded. Use a quiet room and an ordinary test sound or drug-free practice trainer. Do not take or repeat medication for a test.
4. Times are seconds from the first captured sample. Treat all outputs as experimental candidates. The displayed score is an uncalibrated model output. No event means unknown. Do not infer a breath hold from silence.
5. Only the most recent event summary of each mode is stored in app-private files. No raw microphone recording is saved. To inspect on an authorized debugging device, use `adb shell run-as org.breez.ear cat files/replay.json` or `adb shell run-as org.breez.ear cat files/microphone.json`. Clearing app data removes both.

## Build and reproduce

Run from the project root in PowerShell. Set JAVA_HOME to a JDK 17 or 21 installation. Use the Python environment described in [the model card](../ml/MODEL_CARD.md). This app uses standard Android APIs alone. The PowerShell script calls Android SDK Build Tools directly. The default locations are local to this workspace. For a normal SDK set explicit paths.

```powershell
python ml/train_stream.py
python ml/detect.py --stream --validate --date 2018-02-06
python ml/detect.py --stream ml/data/rda/_f1/rec2018-02-06_10h28m57.917s.wav --out android/build/sample.json
./android/build.ps1 -Tools "$env:ANDROID_HOME/build-tools/35.0.0" -Platform "$env:ANDROID_HOME/platforms/android-35/android.jar"
adb install -r android/build/InhalerEarLab.apk
adb shell am start -n org.breez.ear/.MainActivity --ez replay true
```

Skip training to use the included model. The debug signing key is generated locally. This build is debuggable and unsuitable for distribution. Check the upstream dataset licence before distributing weights. The earlier event_gate.joblib and forest.bin remain available for baseline comparison. The app loads only stream.bin.

## Integrating with Kotlin

Copy [Forest.java](app/src/main/java/org/breez/ear/Forest.java), [InhalerDetector.java](app/src/main/java/org/breez/ear/InhalerDetector.java) and [stream.bin](app/src/main/assets/stream.bin) into the host app. Construct the forest once on a worker thread. Construct a detector per session. Use one microphone owner.

```kotlin
val forest = Forest(context.assets.open("stream.bin"))
val detector = InhalerDetector(forest, 16000) { type, tMs, score ->
    val json = InhalerDetector.json(type, tMs, score)
    // Queue json for the session aggregator. Callbacks run on the audio worker.
}
// For each successful AudioRecord.read into a ShortArray, pass only the valid samples.
detector.accept(pcm, count)
// Once, at the end of capture
detector.finish()
```

Input is mono signed PCM16 at 8 or 16 kHz. A 41-tap lowpass precedes 2:1 decimation at 16 kHz. Each 500 ms window advances by 100 ms. The streaming forest predicts the centre class, requiring two consecutive positive windows before emitting an onset. Scores below 0.50 are treated as unknown/background. The initial and final 200 ms have limited context. End-of-stream closes active segments. Timing is on a 100 ms grid and emitted later than the estimated occurrence. Gaps can split events. A single class per window cannot resolve overlapping spray and breath reliably.

Events include actuation, inhale_start, inhale_end, exhale_start and exhale_end. Calculate duration only from a matched pair. The demo has no camera and sets sync_valid=false. For [vision integration](../plan.md), map sample zero using AudioRecord.getTimestamp and the same verified timebase as the camera. Never equate callback delivery time with event time.

## Scope of the measurements

The separate streaming model uses 187 features, including six ordered subwindows of 17 features each. Training used 36,012 sliding windows from 308 RDA recordings. Unannotated centres were treated as background. February 5 was used for development. February 6 was excluded from training and evaluated separately. Both are recording dates in the RDA dataset, not phone tests or independent speaker cohorts.

The [development report](../ml/reports/continuous-stream-2018-02-05.json) and [held-out report](../ml/reports/continuous-stream-2018-02-06.json) use one-to-one matching within ±150 ms. The original 95% clip classification score does not describe this task. On the 17 held-out recordings, only 3 of 21 inhale starts matched. False positives and misses make coordination feedback unreliable.

A real phone replay checks runtime compatibility. A microphone smoke test checks capture. Neither establishes performance at 15 cm. For that evaluation, use an independent synchronized reference, timestamp test events, record noise conditions and distance, include silence and distractor trials, and count misses, false triggers and abstentions. A close microphone labels audible onset, not physiological airflow.
