# Inhaler Ear | Independent project review

17 December 2026 · Scope covers the pasted concept and all eight original files in D:\BREEZ. The folder contains research and designs. It contains no Android project, model, reference recordings, annotations, benchmark outputs or runnable build. That limits this review to design and evidence. Work may exist elsewhere.

## Decision

Keep the idea of one private, spoken observation after a practice session. Start with one question. **Can an ordinary phone distinguish the order of a trainer press and the start of a breath when the two sounds overlap?** Everything downstream depends on the answer. A convincing animation or a correctly detected click alone cannot establish it.

The best initial user is someone who already has instructions for one supported pressurised metered-dose inhaler (pMDI) and wants to rehearse coordination with a drug-free trainer. A parent supervising a child, a person using a spacer and a clinic looking at longitudinal data have different needs. Each deserves separate design and validation.

My proposed feature is **Compare two practice attempts**. Display two strips on the same time scale, each with a press marker and a shaded interval for the estimated breath onset. Show what changed only when both attempts are interpretable. If the intervals overlap too much to establish a change, say so. Keep the pair in memory and clear it on exit. This makes improvement visible without a permanent health record or a misleading six-step grade.

## What each source contributes

| Source | Keep | Resolve |
|---|---|---|
| Pasted concept | A short, accessible interaction and a single spoken takeaway | “Every puff” implies continuous coverage. A user starts a check manually. Remove claims about where a dose landed and future hospital visits. |
| [Project plan](Inhaler%20Ear%20Round%202%20build%20plan.md), lines 32–55, 73–98 | Replayable recordings and an early feasibility decision | Four promised scores become five rows when duration is included. The schedule asks for a detector decision before the implementation exists. Label first, implement a baseline, then run a fresh evaluation. |
| [Acoustics](inhaler_acoustics_science.md), sections a, c, f, g | Strong distinction between device-mounted and distant audio | A whistle, dry powder mechanism or close microphone changes the signal. Remove the suggestion to use expired, used or near-empty medication canisters. Use synthetic fixtures or a purpose-built drug-free trainer. |
| [Android stack](android_ondevice_stack.md), sections 1–5 | Local processing, short audio frames, offline speech fallback | Generic sound categories cannot establish precise onset. Defer camera, model downloads, generative text and hardware acceleration until a measured failure warrants each one. |
| [Validation and regulation](validation_regulation.md), sections 1, 3–5, 7 | Independent labels, uncertainty, consent and bounded claims | The notes acknowledge gaps in primary legal sources. Avoid categorical classification, compliance and ethics-exemption claims. |
| [Business](market_business.md), sections 3, 8–9 | Existing education channels and explicit pricing hypotheses | Disease counts, inhaler users, supported devices and paying active users are different populations. The price of medicine does not establish a training budget. |
| [Demo notes](demo_pitch_practice.md), sections a, f | Distinguish live processing, replay and mock data | The proposed 40–60 cm setup is outside the 15–30 cm test range. A quiet-room result cannot justify use in a busy pharmacy. |
| [Event notes](event_rules.md) | Distinguish public facts from assumptions | The official terms require age 18 or older on 9 December 2026. The official FAQ says teams cannot see live HackTracker data, contradicting the pasted brief. Treat the project independently. [Terms](https://iqoobuilderscup.reskilll.com/terms/) · [FAQ](https://iqoobuilderscup.reskilll.com/) |
| [Ten-page concept deck](Inhaler-Ear-deck.pptx%20-%20Google%20Slides.pdf) | Clear visual explanation of relative timing | Illustrative waveforms, wireframes and hypothetical outcomes supply no performance evidence. See below. |

## What the evidence actually says

The [Eastern India study](https://pmc.ncbi.nlm.nih.gov/articles/PMC8815665/) found at least one error in 93 of 120 pMDI users with asthma in that setting. That figure does not reveal how many pressed early, how often errors occurred at home, or how many this app could help. The missing number for this product is the proportion with a recurring, detectable timing issue.

[Taylor and colleagues](https://pmc.ncbi.nlm.nih.gov/articles/PMC5794789/) used an INCA recording device and a Flo-Tone attachment. Detecting a generated tone is a different task from detecting quiet airflow at a distance. Frame accuracy also answers a different question from whether both events were timed correctly on one attempt. A model can label most frames correctly by recognizing background while missing the short event of interest.

[VisionHealth’s Kata instructions](https://kata-inhalation.com/wp-content/uploads/2025/07/2025-03-31_IFU_Kata_V3.3.2_US_V01.pdf) describe smartphone camera and microphone processing for inhalation feedback. The acoustics file mentions the company’s patent, but the market comparison misses the product. This undermines a broad first-of-kind claim. It does not establish exact equivalence, Indian availability, supported languages or offline operation of every feature. Compare those dimensions directly. Test whether users understand an uncertainty display and a short local-language explanation better than an instructional video alone.

## Which outputs are defensible?

| Proposed output | What can actually be observed | Decision |
|---|---|---|
| Press | A short click or spray-like sound | Detect a candidate on a specified trainer. A sound cannot confirm drug release. |
| Coordination | Difference between two independently identifiable onsets | Primary experiment. Abstain if either event is ambiguous. |
| Slow, deep inhale | Possible duration of audible breath-like sound | Duration alone cannot prove speed, depth, direction or volume. Keep as a research measurement. |
| Breath hold | A quiet interval | Silence also occurs if the mic is blocked or a person moves away. A timer can guide practice but cannot verify a hold. |
| Head angle | Orientation relative to the camera | Phone tilt and head motion are confounded. Optional positioning aid only. |
| Lip seal, shake, prior exhale | Occluded lips, a rattle, or ambiguous airflow | Leave unscored. An instructional checklist must distinguish guidance from measured events. |

The original six-second capture cannot include a proposed 3–5 second inhale followed by about ten seconds of observation, even before setup. A ten-second capture also falls short. Measure waiting time separately from processing latency. Define the latter from the last required sample to visible output and separately to first audible feedback.

## Build sequence for an independent educational prototype

1. **Make the problem reproducible.** Create synthetic test tracks containing a short transient, soft noise with a known onset, both together, neither, and overlapping distractors. Store expected sample indices. Passing these tests verifies arithmetic and software behaviour only.
2. **Build one Android capture path.** Use Kotlin, a foreground screen and microphone permission only. Start at 16 kHz mono PCM16 if supported. Record the actual sample rate and route. Derive timestamps from sample positions. Keep a short rolling buffer so breathing before the press is visible. Keep speech and notification sounds out of capture.
3. **Use identical analysis for live and replay.** Start with 20 ms frames and a 10 ms hop. Estimate background noise, flag sharp transients and independently search for sustained breath-like energy before and after the press. Reject clipping, discontinuities, multiple plausible presses and unresolved overlap. Preserve uncertainty instead of assigning the press time to both events.
4. **Make the decision inspectable.** Return event times, uncertainty, quality flags and a reason for withholding feedback. Render a time strip and play one reviewed local clip. Include text for users who cannot hear it. Test with networking disabled, missing voices, denied permission, interrupted capture and a changed mic route.
5. **Evaluate before adding ML.** Compare a small classifier against the fixed baseline on identical unseen sessions. Keep it only if it reduces wrong confident calls at comparable coverage. A generic sound model can flag background context. Its long analysis window alone is poor evidence for millisecond precision.
6. **Choose a branch.** If timing is reliable only in quiet conditions, limit use to those conditions. If only the press is detected, offer paced practice with a detected marker and no breath score. If neither event is reliable, provide a guided animation with no sensing claim. Do not ask users to exaggerate breathing to rescue the detector.

### A decision rule worth testing

Define Δ = press time − breath onset. A negative value means the press came first. Suppose the press is at 2.00 s and breath onset is estimated at 2.08 s. The point estimate is −80 ms. With illustrative uncertainty of ±40 ms for the press and ±120 ms for the breath, the possible difference spans −240 to +80 ms. Either order is possible. The correct display is “I couldn't tell which came first.”

Use empirically estimated error bounds and test their coverage. The proposed −200 to +500 ms range is a design assumption. Neither it nor a three-second duration threshold should appear as a clinical pass mark. Even a very accurate timestamp cannot validate the interpretation attached to it.

## Evidence plan and stop conditions

- Start with bench tests. For any human recordings, establish consent, retention, supervision and applicable ethics review before collection. Use a purpose-built drug-free trainer only. Do not use active, expired or borrowed medication, prompt repeat doses, or change prescribed technique. Document whether the trainer adds a whistle or lacks a representative spray.
- A second mic can give a useful acoustic reference. It does not directly establish airflow onset. Synchronize at both ends to check drift. Have two reviewers label independently without seeing predictions. Retain ambiguous labels and report disagreement. Without an independent airflow reference, describe results as agreement on audible onset.
- Preserve the original 25/30 within ±150 ms at 15 cm as an exploratory target. The later plan relaxes it to 24/30 with no rationale. Freeze the target first. Count misses and abstentions as unsuccessful in that denominator. Report the separate 28/30 press target at each distance. No result is available yet.
- If using 60 initial positive trials, specify 15 per combination of 15 or 30 cm and quiet or fan noise. Add separate negative controls for taps, keys, speech, breath alone, press alone and silence. Include closely overlapping sounds. Report each condition separately. These small cells are diagnostic.
- The plan changes speaker, phone and noise together between groups. That makes failures difficult to attribute. Cross the same conditions across speakers and phones. Keep each person's sessions together across train/test splits. If two phones capture one attempt, both copies belong in the same split. Never tune on the final evaluation.
- Report all trials, reference-readable trials, scored trials, correct order, wrong order, abstentions, false detections on negatives, median and 90th percentile absolute timing error, and signed bias. Show error for Δ itself. Report per-person results because repeated attempts are correlated.
- Example only: 18 correct, 2 wrong, 10 withheld gives 90% correct among scored attempts, 67% coverage and 60% correct across all attempts. A lone “90% accurate” hides most of the product risk. Check for premature or falsely reassuring feedback separately.

## Privacy, safety and business

Separate a consented research recorder from the everyday app. The plan mixes WAV export and cloud training with an unconditional local-only promise. Keep raw recordings out of source control, cloud training, analytics, crash reports and backups by default. Verify deletion, offline speech and network behaviour before claiming privacy. A remote clinic dashboard and per-user sponsor billing each need an explicit data design. A local summary shown in person is simpler.

Avoid statements that a dose failed, that medication reached the lungs, or that another dose is needed. A failed reading should end with a neutral message. Have a qualified clinician review educational wording and translations before real use. [CDSCO’s July 2026 guidance](https://www.cdsco.gov.in/opencms/export/sites/CDSCO_WEB/Pdf-documents/Guidance-document-on-Medical-Device-Software-under-MDR-2017.pdf) makes intended medical purpose relevant. Obtain a product-specific assessment before deployment. A disclaimer alone cannot establish classification.

The deck’s ₹90 lakh annual example assumes 50,000 people billed for all 12 months at ₹15. If 50,000 people enroll and average two billable months, revenue is ₹15 lakh. A one-time ₹50–150 activation fee would yield ₹25–75 lakh for 50,000 qualifying activations. These are alternative gross scenarios before costs. The clinic hypothesis gives ₹9.99 lakh from 1,000 clinics at ₹999/year. None establishes demand or profitability.

First test a pharmacy teaching workflow. Ask who currently demonstrates technique, how much time a second check takes, what counts as a completed practice session, who has budget, and whether a local-only summary is enough. Compare independent completion, comprehension of the feedback and staff time against existing instruction. Track what users think “couldn't tell” means. If they interpret it as an instruction to take more medicine, stop and redesign.

## Deck review by page

| Page | Finding |
|---|---|
| 1 | The photo makes the device clear. The universal promise implies reliable error detection. The team field is a placeholder. |
| 2 | The denominator is useful. “Every puff” and the repeated-error timeline go beyond the cited single assessment. |
| 3 | The particle diagram implies measured deposition. A relative timing diagram would explain the concept without suggesting the phone sees inside the lungs. |
| 4 | Wireframes mix measured steps, guidance and seeded history. Add an unscored state with text and icons. Red and green alone are ambiguous. |
| 5 | The 48 kHz diagram conflicts with the 16 kHz plan. Document the actual capture rate, any resampling and which components run. |
| 6 | The illustration is labelled, but the time axis cannot demonstrate a full hold. The second example cannot establish six correct steps. |
| 7 | Include direct smartphone alternatives such as Kata. Remove “every puff” and unverified assertions about competitors. |
| 8 | The strongest page turns feasibility into a test. Add negatives and distinguish a close-mic comparison from airflow measurement. |
| 9 | The patient story is hypothetical and implies a treatment decision. Separate illustrative economics from observed behaviour. |
| 10 | Several references are domain names or placeholders. Link claims directly to primary sources and distinguish hardware-assisted research. |

**Bottom line:** The most informative next artifact is a replayable set of labelled examples containing both successes and failures. Until that exists, the timing feature is a hypothesis and the rest of the product should work safely without it.
