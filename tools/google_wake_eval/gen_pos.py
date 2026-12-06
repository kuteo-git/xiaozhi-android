import glob, os, random, subprocess, sys
import numpy as np, soundfile as sf

OUT = sys.argv[1]
NOISE = glob.glob("/Volumes/Data2/git/robot-esp32/services/wakeword_training/data/audioset_16k/**/*.wav", recursive=True)
os.makedirs(OUT, exist_ok=True)
random.seed(7)

EN = ["Samantha", "Daniel", "Karen", "Moira", "Rishi", "Aman", "Fred", "Ralph", "Kathy", "Junior", "Albert",
      "Reed (English (US))", "Sandy (English (US))", "Shelley (English (US))", "Eddy (English (US))",
      "Flo (English (US))", "Grandma (English (US))", "Grandpa (English (US))", "Rocko (English (US))"]
PHRASES = {"ok": "OK Google", "okay": "Okay Google", "hey": "Hey Google"}
VI = {"ok_vi": "Ô kê Gu gồ", "hey_vi": "Hây Gu gồ", "ok_vi_cmd": "Ô kê Gu gồ, mở nhạc đi", "hey_vi_cmd": "Hây Gu gồ, tắt đèn"}


def tts(voice, text, rate, path):
    subprocess.run(["say", "-v", voice, "-r", str(rate), "-o", path, "--data-format=LEI16@16000", text], check=True)


def noise_at(n, snr_db, speech):
    a, _ = sf.read(random.choice(NOISE), dtype="float32")
    if a.ndim > 1:
        a = a.mean(axis=1)
    a = np.tile(a, n // max(len(a), 1) + 1)[:n]
    ps, pn = np.mean(speech ** 2) + 1e-9, np.mean(a ** 2) + 1e-9
    return a * np.sqrt(ps / (pn * 10 ** (snr_db / 10)))


jobs = [(v, k, t) for v in EN for k, t in PHRASES.items()] + [("Linh", k, t) for k, t in VI.items()]
for voice, key, text in jobs:
    for rate in (150, 190):
        raw = os.path.join(OUT, "tmp.wav")
        tts(voice, text, rate, raw)
        s, _ = sf.read(raw, dtype="float32")
        pad = np.zeros(8000, dtype="float32")
        s = np.concatenate([pad, s, np.zeros(16000, dtype="float32")])
        for snr in (None, 15, 5):
            y = s if snr is None else s + noise_at(len(s), snr, s[s != 0])
            y = y / max(1.0, np.abs(y).max())
            name = f"{key}__{voice.split()[0]}__r{rate}__snr{snr or 'clean'}.wav"
            sf.write(os.path.join(OUT, name), y, 16000, subtype="PCM_16")
os.remove(os.path.join(OUT, "tmp.wav"))
print(len(glob.glob(os.path.join(OUT, "*.wav"))), "positives")
