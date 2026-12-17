# Santhosh: data collection, validation, pitch, submission and two app modules

You own four things:
1. **The data**: the trainer inhaler, volunteers and recording sessions. Without it, Nithin has nothing to train or test.
2. **The proof**: rater labels and the live validation run.
3. **Everything judges read or watch**: Reskilll, deck, demo video, team video, business case, claims.
4. **Two small Kotlin modules in the app** (section 2b): speech and performance logging. Balaji owns the rest of the app.

Deadline for Round 2: freeze **19 Dec 20:00**, upload to Reskilll **20 Dec by 15:00 IST**. If a day slipped, keep the order and drop the items marked *stretch*.

---

## 0. Read this first: what NOT to do

- **Never use a patient's active medicine** for recordings. Use a trainer/placebo pMDI or an empty canister in its actuator. Ask a pharmacist whether the empty one still clicks and sprays like a real one.
- **No real patients** in the recordings or videos. Testing patients needs an ethics committee letter (ICMR). Team members and consenting healthy adult friends are fine as a "technical pilot".
- **No volunteers' faces or voices in public files.** The event terms ban others' personal data in submissions. Volunteers' recordings stay on the team drive; only team members appear on camera.
- **No claims we can't back** (section 7). No "fewer asthma attacks", no "most of the dose hit your throat", no "45.6%".
- **No new features after the 19 Dec 20:00 freeze.**

## 1. What you deliver (definition of done)

| # | Deliverable | Due |
|---|---|---|
| 1 | Reskilll 8-question table answered; mentor contacted; AI credits claimed | 17 Dec 19:00 |
| 2 | Trainer/empty pMDI + recording rig ready; spike recordings (60 puffs) to Nithin | 17 Dec 21:30 |
| 3 | Collection session 1 (speakers 1–4) | 18 Dec 10:00 |
| 4 | Collection session 2 (speakers 5–8) | 18 Dec 17:00 |
| 5 | English + Hindi fix sentences, checked by a native Hindi speaker; clips recorded | 18 Dec 17:00 |
| 5b | `FixSpeaker.kt` + `PerfLog.kt` with tests, handed to Balaji | 18 Dec 21:00 |
| 6 | Live validation: 40–50 scripted puffs on the app + rater sheet | 19 Dec 16:00 |
| 7 | Demo video (≤2:30), team video (~75 s), deck PDF (10 slides) | 19 Dec 24:00 |
| 8 | Everything uploaded, confirmation screenshot | 20 Dec 15:00 |

## 2. Shared contract (same text in all three docs: do not change without telling the others)

**Audio format:** WAV, 16 kHz, mono, 16-bit PCM. Recorded with the app's Recorder screen (Balaji delivers it on 17 Dec evening).

**File name:** `S{speaker:02d}_d{distance_cm}_{noise}_{condition}_r{rep:02d}.wav`
- noise: `quiet`, `fan`, `tv`, `street`
- condition: `ok`, `early` (press before breathing in), `late` (press 1+ s after breathing in started), `short` (inhale < 2 s), `nohold` (breathe out right away), `headdown` (chin down)
- example: `S03_d15_fan_early_r07.wav`

**Label CSV:** `file,event,t_ms,rater`, with event one of `actuation`, `inhale_start`, `inhale_end`, `next_breath`.

**Raw audio never goes into the public repo.** It stays on a shared private drive.

## 2b. Your tech part: speech and performance modules

These are self-contained Kotlin files in Balaji's app. Build them in a scratch Android project or straight in the repo, on your own branch.

Interfaces Balaji calls (do not change them):
```kotlin
object FixSpeaker { fun init(ctx: Context); fun speak(fixId: String, lang: String /* "en" | "hi" */); fun shutdown() }
object PerfLog   { fun init(ctx: Context); fun record(checkMs: Long, detectorMs: Long, cameraFps: Float); fun lastRows(n: Int): List<Map<String, String>> }
```
`PerfLog.record` itself reads memory, battery and thermal headroom; the caller passes only the three timings.

### Speech module: `app/src/main/java/app/breez/speech/FixSpeaker.kt`

- Your sentences (section 6) go in `res/values/strings.xml` (English) and `res/values-hi/strings.xml` (Hindi), one string per error type.
- Recorded clips go in `res/raw/fix_{error}_{lang}.ogg`.
- Order of attempts:
  1. `TextToSpeech` with the Google engine. Check `isLanguageAvailable(Locale("hi","IN"))` and that a voice is installed.
  2. If not available, play the clip with `MediaPlayer`.
- The language is picked in a settings toggle (English / Hindi). The device locale is the default.
- *Stretch (only if the golden path works by 19 Dec 12:00):* LiteRT-LM with `gemma-4-E2B-it.litertlm` (about 2.6 GB, sideloaded, **not** in the APK).
  - Prompt: rephrase the fixed sentence kindly in under 20 words, adding no medical advice.
  - Keep a 2 s timeout; fall back to the fixed sentence if it's late.
  - Skip it if `PowerManager.getThermalHeadroom(10)` > 0.8.
  - Engine start can take about 10 s, so start it at app launch in the background.
  - It is behind a flag that is off by default.

### Performance module: `app/src/main/java/app/breez/perf/PerfLog.kt` (phone readiness = 15 points)

For each check, append to `filesDir/perf.csv`:
`timestamp, check_ms, detector_ms, camera_fps, pss_mb, battery_pct, thermal_headroom, thermal_status`
- `check_ms`: tap to result shown.
- `detector_ms`: time inside `InhalerDetector.detect`.
- `pss_mb`: `Debug.getPss()/1024`.
- `battery_pct`: `BatteryManager.BATTERY_PROPERTY_CAPACITY`.
- `thermal_headroom`: `PowerManager.getThermalHeadroom(10)`. It can be NaN; don't call it more than once a second.

Report battery as % drop over 20 checks, not instantaneous mA: instantaneous mA readings are unreliable. The Perf screen shows median and maximum values.

### Tests for your modules
- `PerfLogTest.kt`: records 3 rows and reads them back.
- Manual test: speak all 8 fixes in English and Hindi on 2 phones, one with the Hindi offline voice removed, to prove the clip fallback works.

### Codex prompts for your modules
1. "Create `speech/FixSpeaker.kt` (object) per the interface in docs/team/03-santhosh-data-pitch.md section 2b. Use Android TextToSpeech with the Google engine (`com.google.android.tts`). On init, check `isLanguageAvailable` for en-IN and hi-IN and whether a voice is installed. `speak` uses the string resource `fix_<id>` in that language; if TTS is not ready or the language is missing, play `res/raw/fix_<id>_<lang>.ogg` with MediaPlayer. No network."
2. "Create `perf/PerfLog.kt` (object) per section 2b. Append CSV rows to filesDir/perf.csv with columns `timestamp, check_ms, detector_ms, camera_fps, pss_mb, battery_pct, thermal_headroom, thermal_status`. Use Debug.getPss, BatteryManager.BATTERY_PROPERTY_CAPACITY and PowerManager.getThermalHeadroom(10), called at most once per second (it can return NaN). Add `lastRows(n)` and a JUnit/Robolectric test."

## 3. Today (17 Dec): before anything else

**Reskilll dashboard and mentor.** Answer these. If nothing is published, use the default.

| # | Question | Default if no answer |
|---|---|---|
| 1 | Exact deadline hour and timezone | Submit by 15:00 IST, 20 Dec |
| 2 | Demo video length, format, upload or link | 2:30, MP4 1080p, plus an unlisted YouTube link |
| 3 | Team video length; must all members appear? | 75 s, all three on camera |
| 4 | Deck format, slide cap, template | PDF, 10 slides |
| 5 | Repo public or private? APK required? | Public repo + APK in GitHub Releases |
| 6 | Does Round 2 code carry into the finale? | Assume yes, but the finale must add visible new work |
| 7 | Can finalists bring pre-downloaded open-source model files and a laptop? | Yes, with attribution (laptop is allowed) |
| 8 | Can volunteers appear in videos? | Team only |

**Buy and borrow:**
- A trainer/placebo pMDI if any chemist or medical-supply shop has one. No Indian supplier was found online, so ask a pharmacist, or a chest physician (they use them for teaching).
- Otherwise get 1–2 empty canisters in their actuators (blue salbutamol type), checked by a pharmacist.
- One actuator per volunteer, or alcohol wipes between users. A cheap phone stand or a stack of books.

**Recording rig (photo it for the deck):**
- Phone A (the "app phone") on a stand at mouth height, measured **15 cm** from the mouthpiece, later **30 cm**. Use a tape measure.
- Phone B (the "reference") held at the inhaler by the volunteer's other hand, or taped to the table next to it, also recording. It hears the breath clearly, so it is our ground truth for timing.
- Start both, then **clap once** in front of both (this syncs them). Then do the puff.
- Phone C, or a laptop webcam, records video from the side for the head-angle and step ground truth. Keep it private.

**Consent line** (volunteer reads it at the start of their first file): "I agree to record my breathing for the Breez technical test; I'm over 18; no patient data."

**Spike (by 21:30):** 30 puffs at 15 cm and 30 at 30 cm, half quiet and half with a fan on, by one team member. Give them to Nithin. He decides by 22:30 whether we go with path A or fallback B.

## 4. Data collection protocol (18 Dec)

**Per volunteer, 16 puffs × 2 distances = 32 files, about 25 minutes:**

| Condition | Reps at 15 cm | Reps at 30 cm | How to do it |
|---|---|---|---|
| ok | 4 | 4 | Breathe out away, seal lips, start a slow breath in, press, keep breathing in 3–5 s, hold 10 s |
| early | 3 | 3 | Press, then start breathing in about 1 s later |
| late | 2 | 2 | Breathe in, press about 1.5 s after the breath started |
| short | 2 | 2 | Quick sharp breath in under 2 s |
| nohold | 2 | 2 | Breathe out immediately after the inhale |
| headdown | 3 | 3 | Chin down toward the chest the whole time |

- **Noise:** speakers 1–4 in a quiet room (session 1); speakers 5–8 split between fan, TV and street noise near a window (session 2).
- **Phones:** session 2 on a different phone model if you have one. The finale is on an iQOO 16, so cross-phone results matter.
- **Hold out:** decide now that speakers 7 and 8 are the test set. Nobody tunes anything on them.
- **Noise clips for training:** 5 minutes each of fan, TV, street and a crowded room on Phone A, with no puffs. Name them `NOISE_fan_01.wav` etc.
- **Log sheet** (Google Sheet): file name, speaker, any note ("coughed", "dropped inhaler"). Bad takes get a note, not deletion.

**Expected total:** 8 speakers × 32 = 256 files. That matches the plan's target of 150–250 labelled puffs with enough errors per type.

## 5. Labelling and live validation

**Labelling (18 Dec, with Nithin):**
- Open each WAV in Audacity and switch to spectrogram view.
- Add a label track (Ctrl+B) and put markers named `actuation`, `inhale_start`, `inhale_end`, `next_breath`. Use Phone B's recording and the side video to confirm.
- You label **20% of the files independently** (Nithin labels all), so we can report rater-vs-rater agreement.
- Export labels: File → Export → Labels, and save as `<wavname>.txt`.

**Live validation (19 Dec, 12:00–16:00):** this is the number that goes in the deck.
1. Write a script sheet of 48 puffs: 8 of each condition, in shuffled order, by 2–3 people, using the final app on the real phone.
2. For each puff, the app saves its result JSON. You and one other person each write what actually happened (rater sheet: puff #, condition intended, what you saw).
3. Nithin's `evaluate.py` produces:
   - the per-step confusion matrix;
   - sensitivity and specificity;
   - Cohen's kappa of the app vs the raters, with the raters vs each other beside it;
   - timing errors in ms.
4. Write the **limitations table**: one phone model; healthy adults, not patients; trainer inhaler; n per error about 8 (so roughly ±25 points); no spacer or dry-powder inhaler.

## 6. Fix sentences (needed by your `FixSpeaker` on 18 Dec, 17:00)

Keep them short and calm, with no drug or dose advice. Write the English versions; have a native speaker translate and check the Hindi.

| Error | English |
|---|---|
| early | "You pressed before breathing in. Start breathing in slowly first, then press." |
| late | "You pressed late. Press as soon as you start breathing in." |
| short | "Your breath in was short. Breathe in slowly for 3 to 5 seconds." |
| nohold | "Hold your breath for about 10 seconds after the puff." |
| headdown | "Lift your chin a little while you take the puff." |
| all_ok | "Well done. All steps looked right." |
| no_breath | "I could not hear your breath. Move the phone closer and breathe in through your mouth." |
| no_press | "I didn't hear the inhaler press. Try again with the phone 15 cm away." |

Record each in your own voice, in English and Hindi, as `fix_{error}_{en|hi}.ogg` in a quiet room. These are the fallback when the phone has no offline voice.

## 7. Claims sheet: what we say and never say

| Say | Never say |
|---|---|
| "77.5% of 120 pMDI users made at least one technique error in an Eastern-India hospital study" (Akhoon & Brashier, Perspect Clin Res 2022;13(1):17-24) | "45.6%", "half of all Indians", "75% in…" |
| "Coaches inhaler technique; helps you practise" | "diagnoses", "treats", "reduces attacks", "improves asthma control" |
| "Less of your medicine may reach your lungs" | "Most of the dose hits your throat" |
| "In our technical pilot with N healthy adults…" with the real numbers and n | Any accuracy without n, or from another paper presented as ours |
| "Everything runs on the phone; the app has no internet permission" | "HIPAA/DPDP certified" |
| "Pressing out of time and chin not raised were the critical errors in the CRITIKAL study" | "Clinically validated" |
| Business prices labelled "hypothesis" | Prices as facts |

**Regulatory line for the deck and Q&A:** "Breez is a technique-practice tool with no diagnosis, dosing or treatment claims. India's 2026 medical device software guidance (CDSCO) excludes software solely for education or training. If we later add clinician dashboards or control scores, we expect Class A/B and would register." This is our reading of law-firm summaries; we have not checked it against the original PDF.

**Privacy line:** "Audio and video are processed in memory and discarded. Nothing is uploaded. Any sharing with a doctor would be opt-in, with explicit consent under the DPDP Act, and parental consent for under-18s."

## 8. Business case (Business viability = 20 points)

Use sourced numbers. Label everything else as a hypothesis.

- **Burden:** India has about 35 million people with asthma (Global Asthma Report 2022) and about 32 million asthma plus 36 million COPD cases (GBD 2021, via a WHO SEARO overview). Fewer than 10% of diagnosed asthma patients use inhaled steroids daily.
- **Market:** all respiratory drugs in India were worth ₹18,520 crore for the year to Oct 2025, growing about 15%. Cipla's Foracort alone passed ₹1,000 crore. Asthalin (200 doses) costs ₹169.88, Foracort (120 doses) ₹381.76.
- **The buyer already exists:**
  - Cipla runs the Breathefree app and programme, with inhaler training.
  - In Nepal, Cipla enrols patients via QR codes at hospitals, clinics and pharmacies: the same channel as our "QR on the box".
- **Reality check (say it, judges respect it):**
  - A Lupin digital-health head says programmes get renewed only at 20–30% active users at 3–6 months.
  - About 89% of app users drop off after day one.
  - So price **per activated patient**, not per download.
- **Comparable:** ResMed bought Propeller Health for $225M in 2019. It was a sensor-based inhaler platform; we need no sensor.
- **Sizing (hypothesis, arithmetic shown):**
  - 3–8 million active pMDI users (our estimate, no source).
  - Reach 0.5–2% in 3 years = 15,000–160,000 users.
  - At ₹180 per user per year (₹15/month, paid by a brand programme), that is ₹27 lakh to ₹2.9 crore a year.
  - Clinics at ₹999/year are a distribution channel, not the revenue.
- **Next step to validate:** call 3 brand patient-programme teams and 5 chest clinics after Round 2. Until then, we have no customer evidence.

## 9. Videos and deck

**Demo video (≤2:30, check the Reskilll limit):**

| Time | Shot | Words |
|---|---|---|
| 0:00–0:15 | You holding a trainer inhaler; text "77.5% made errors" + source | "Most inhaler users in an Indian hospital study made mistakes. Nobody checks at home." |
| 0:15–0:30 | Phone on a stand, airplane mode visible | "Just the phone. No sensor, no internet." |
| 0:30–1:15 | A teammate presses early. Screen recording (scrcpy) side by side with an over-the-shoulder shot; the red row; the phone speaks the fix | (the phone's voice) |
| 1:15–1:35 | Second try, all green | "Second try: fixed." |
| 1:35–2:05 | Replay screen: waveform with markers; Perf screen numbers | "The detector runs on the phone in X ms. Here's battery and heat over 20 checks." |
| 2:05–2:30 | Validation table with n; limits in one line; business one-liner | "Tested on N puffs from 8 adults. Next: brand patient programmes." |

- Record the screen with `scrcpy --record demo.mp4`. To capture the phone's mic, add `--audio-source=mic`.
- Shoot in daylight; no background music with copyright issues.
- Add captions.
- Never show volunteers.

**Team video (~75 s):** each person 20 s: name, role in this build, and one honest line on why (e.g. someone in the family uses an inhaler, if true). End on one shot of all three with the phone rig.

**Deck (10 slides, PDF):** reuse `iqoo/iqoo-inhaler-ear/build_deck.py` (rename it to Breez if that's the new name). Changes from Round 1:
- Slide 4: real app screenshots replace the wireframes.
- Slide 6: real waveform with markers from our data.
- A new results slide: confusion matrix, kappa, timing error, n, limits. Swap it in for one of the weaker slides.
- Slide 8: the actual day-1 spike result.
- The business slide: the section 8 numbers.

Run the deck's anti-slop check:
`python .claude/skills/hackathon-deck/scripts/slop_check.py deck.pptx --mode submission`

**README (non-technical part, your job):**
- a one-line description;
- a 15–30 s GIF of the golden path;
- the problem with its source;
- the results table;
- limits;
- privacy;
- "not a medical device" line.

Balaji and Nithin write the build and model sections.

## 10. Day plan

**17 Dec**
- 18:00: Reskilll table, mentor message, AI credits.
- 18:30: get the inhaler and rig.
- 19:30–21:30: spike recordings; hand to Nithin.
- 22:30: go/no-go with the team.

**18 Dec**
- 08:00–10:00: session 1.
- 10:00–13:00: labelling with Nithin; fix sentences to the native checker.
- 14:00–17:00: session 2; record the clips.
- 17:00–21:00: `FixSpeaker` + `PerfLog` with Codex; test on 2 phones; hand to Balaji by 21:00.
- 21:00–24:00: claims sheet, business slide; review first metrics with Nithin.

**19 Dec**
- 08:00–12:00: deck v1, validation script sheet, video storyboard, test scrcpy. *Stretch:* Gemma rephrase inside `FixSpeaker` only if Balaji's golden path works by 12:00.
- 12:00–16:00: live validation.
- 16:00–20:00: shoot the demo and team videos.
- 20:00: **freeze**.
- 20:00–24:00: edit the videos, deck v2 with the real numbers.

**20 Dec**
- 08:00–10:00: cross-check every number in the deck, README and videos against `metrics.csv`.
- 10:00–12:00: export the PDF, render the videos.
- 12:00–14:00: upload to Reskilll; confirm all items show.
- 14:00–15:00: screenshot the confirmation. Stop.

## 11. Codex prompts you can paste

1. "Update iqoo/iqoo-inhaler-ear/build_deck.py: replace the wireframe images on slides 1 and 4 with these screenshots [paths]; add a results slide after slide 6 with a flat table read from ml/reports/metrics.csv and the confusion matrix PNG; keep the existing design system. Then run slop_check.py and fix any FAIL."
2. "Write a Python script that reads the rater sheet CSV (puff, intended_condition, rater1, rater2) and the app's result JSONs, and prints Cohen's kappa for rater1 vs rater2 and app vs consensus per step, with n."

Codex drafts; you check every number against the CSVs before it goes public.

## 12. After Round 2: finale prep (22–25 Dec, only if we're in the top 15)

- RSVP by 22–23 Dec, or our place goes to the next team.
- Collect 1 minute of calibration audio on an iQOO 16 if anyone can access one (the cross-device fix from the research). Otherwise plan to record it in the first hour of the finale.
- Pack:
  - trainer inhalers;
  - disposable mouthpieces or alcohol wipes, for judges to "try it";
  - a phone stand and a tape measure;
  - the backup demo video offline on a laptop.
- Pre-download model files to the laptop.
- Rehearse the 3-minute pitch 5 times, with about 90 seconds of it live demo.
- Prepare answers to:
  - How accurate, with n?
  - Is it a medical device?
  - Privacy?
  - Who pays?
  - Why the phone and not a sensor?
  - What about the noisy hall? (Answer: 15 cm stand, noise-floor calibration, "could not hear you" message.)
