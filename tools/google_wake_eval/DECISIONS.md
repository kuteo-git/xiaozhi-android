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

## Early finalize (2026-12-06)
Symptom: the chime came 1-3 s after "Ok Google". On the R1 (a clip played through its own speaker, 5 runs):
"google" ends -> wake 1.05-1.21 s; the Vosk worker had no lag, the final decode took ~120 ms, the chime
call ~10 ms. The bulk is Vosk closing an utterance only after ~0.8 s of silence (`latency.py`: median
0.78 s on the Mac), and not at all while the user goes on into the request. vosk-android 0.3.47 has
no endpointer setting.

Rule now (`GoogleWakeStream`): once the partial opens with the phrase for 3 frames running (180 ms),
force FinalResult() and judge it as before. `early.py`, same 366 positives and 9.4 h of negatives:

| rule | wake after "google" ends | detect EN clean / 15 dB / 5 dB | VI 5 dB | false wakes/h | real VI speech/h |
|---|---|---|---|---|---|
| final only | +0.78 s | 111 / 96 / 72 of 114 | 8/8 | 0.8 | 0 |
| early, 1 frame | -0.15 s | 101 / 84 / 56 | 6/8 | 1.5 | 2.4 |
| early, 2 frames | -0.09 s | 111 / 94 / 72 | 6/8 | 2.5 | 3.7 |
| **early, 3 frames (chosen)** | **-0.03 s** | 110 / 95 / 73 | 6/8 | 1.8 | 1.2 |
| early 3, threshold 0.95 | -0.03 s | 111 / 95 / 72 | 6/8 | 1.4 | 1.2 |

A stricter threshold does not separate: the false "ok google"s score near 1.0. The user chose speed
over the extra ~1 false wake an hour of continuous talk. On the R1 the clip played through the speaker
woke 1.81-2.08 s after the clip started, against 2.46-2.62 s before (~0.55 s sooner): the forced final
decode takes 270-400 ms there, and the worker went from 11-12% to 16% of total CPU. Self-test agrees
with the Mac on 22/22 clips, wake time included.
