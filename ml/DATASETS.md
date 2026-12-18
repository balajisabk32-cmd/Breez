# Inhaler Ear audio data

## Start with paired events

Open [paired_events.csv](data/rda/paired_events.csv). It lists the Drug (actuation sound) and Inhale intervals for the 173 recordings with at least one of each. Paths are relative to [data/rda](data/rda/). Start with [this recording](data/rda/_f1/rec2018-01-22_17h41m33.475s.wav). A file can have multiple intervals. Inspect them before assigning any pairing or coordination score. Labels describe sounds. They do not establish medical correctness, airflow onset, or breath holding.

## RDA benchmark

Downloaded the data directory of the [researchers' RDA repository](https://gitlab.com/vvr/monitoring-medication-adherence/rda-benchmark) at commit f3b313c6176d562c40b1ccb39702e5f1d337e468. [Dataset DOI](https://doi.org/10.21227/g84h-ma24). The local data folder is excluded from Git. Check licence and attribution terms before redistribution.

| Folder | WAV files | With both actuation and inhale labels |
|---|---:|---:|
| _a1 | 52 | 0 |
| _f1 | 238 | 164 |
| _g1 | 69 | 9 |
| _a0 | 2,000 half-second classification clips | Separate single-event clips |

Each folder retains the upstream annotation.csv. The short clips have 500 examples each of Drug, Inhale, Exhale and Noise. Avoid treating these clips as independent evaluation data alongside full recordings because their source material may overlap. Splitting by folder alone would also give very uneven class coverage.

[recordings.csv](data/rda/recordings.csv) lists all 359 full recordings. [events_ms.csv](data/rda/events_ms.csv) retains the original annotated sample positions and divides by 8 for milliseconds. One recording, _f1/rec2018-02-02_01h58m20.818s.wav, has no annotation rows. Do not assume unlabelled audio is silence.

All RDA WAVs were read and checked as 8 kHz mono PCM16. Use the header sample rate. Frequencies above 4 kHz are unavailable even when upsampling to 16 kHz. The proposed 4–8 kHz spray detector therefore cannot be evaluated on these recordings. Keep all versions of one recording in the same split. Evaluate on original clips separately from augmented clips. The source microphone was on the inhaler. No phone-at-distance accuracy can be inferred.

## Optional noise

[DEMAND kitchen channel 08](data/DKITCHEN_ch08.wav) is one complete 16 kHz mono PCM16 recording (300.004 seconds) from [Zenodo](https://zenodo.org/records/1227121). Verified against the ZIP entry CRC32 and read every frame. The multichannel download timed out. Only this channel was retained. Match sample rates before mixing.
