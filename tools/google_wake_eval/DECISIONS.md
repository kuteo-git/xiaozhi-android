# "Ok Google" wake engine for the R1: decision trail (2026-12-05 night)

Goal: wake the R1 with "Ok Google" / "Okay Google" / "Hey Google", pick it in the panel, tune sensitivity.

## Engine
- Vosk grammar recognition, model `vosk-model-small-en-us-0.15`, grammar `["ok google","okay google","hey google","[unk]"]`.
  Same approach as the upstream `cai_dat_ai` voicebot 2.0.6.8 APK (read its dex strings, not its code).
- Porcupine rejected: needs an online AccessKey, free keys reportedly ended 2026-06-30.
- Model downloaded at runtime (41 MB zip), `Gr.fst` (24 MB) deleted after writing `graph/words.txt` from its symbol table.
  Verified on the Mac: identical results without Gr.fst (`fst_words.py`). Model on disk 47 MB. R1 has 309 MB free, 512 MB RAM.

## Measurement (Mac, `evalg2.py` -> `res_words.json`, `rules.py`)
Positives: 366 clips, macOS `say`, 19 English voices + Vietnamese voice Linh saying "Ô kê Gu gồ" / "Hây Gu gồ" (with and without a command after),
2 rates, clean / 15 dB / 5 dB SNR with AudioSet noise. Negatives: 9.4 h (real Vietnamese speech 0.8 h, a 3.3 h sample of FLEURS read Vietnamese + VieNeu TTS sentences,
real room noise, robot voice, music 1.7 h, AudioSet 2.8 h). 60 ms frames like the app. One run (the recognizer is deterministic).

| rule | false wakes/h | real VI speech/h | detect EN clean | EN 15 dB | EN 5 dB | VI accent |
|---|---|---|---|---|---|---|
| partial results | 89.6 | 140.6 | 0.98 | 0.96 | 0.80 | 1.00 |
| final, google conf >= 0.5 | 8.5 | 17.1 | 0.98 | 0.94 | 0.78 | 1.00 |
| final, min(first*, google) >= 0.9 | 2.8 | 2.4 | 0.97 | 0.89 | 0.68 | 1.00 |
| **+ phrase starts the result, >= 0.9 (chosen)** | **1.6** | **0.0** | 0.97 | 0.84 | 0.63 | 1.00 |

first* = 2 x conf for ok/okay (the two grammar entries split the posterior; a clear "Okay Google" scores 0.50), raw conf for hey.
Remaining false wakes at 0.9 are in the FLEURS + VieNeu sample (4.0/h; each clip starts fresh, so the start rule cannot help there) and AudioSet (0.4/h).
Duration of "google" was tried as a third filter and dropped: true and false durations overlap (0.27-0.75 s vs 0.27-0.69 s).

Limits: positives are synthetic voices, not the R1 microphone or the household's voices. The numbers rank rules; they do not predict the R1.

## Sensitivity
threshold = 1 - 0.5 x sensitivity, sensitivity 0..1, higher = easier. Default 0.2 (threshold 0.90). 0.5 -> 0.75 (~3/h), 1.0 -> 0.5 (~5/h).

## On the R1 (2026-12-05 23:50)
- vosk-android 0.3.75 + JNA 5.19.1 failed to load (ExceptionInInitializerError in Native.register). 0.3.47 + 5.13.0 loads.
- `vosk-wake` thread: 11-12% of total CPU (about half of one Cortex-A7 core), from three `top -t` samples with the mic running.
- `/api/wake/selftest` on 22 clips (13 positives, 3 known Mac false wakes, 4 real Vietnamese speech, 2 music): R1 verdicts match the Mac 22/22.
- Not done: a spoken "Ok Google" into the R1's microphone (night, the speaker was kept at volume 0).

Data paths in the scripts point at robot-esp32/services/wakeword_training/data. Run: `python gen_pos.py pos`, `python evalg2.py`, `python rules.py`.
