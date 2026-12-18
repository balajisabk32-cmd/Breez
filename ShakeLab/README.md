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
