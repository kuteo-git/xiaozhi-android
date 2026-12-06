"""Wake latency of the app's Vosk rule: audio time from the end of "google" to the frame that fires.

python latency.py [pos_dir] [max_ok_s]  -> exits 1 if the median latency exceeds max_ok_s.
"""
import glob, json, os, statistics, sys
from collections import defaultdict
import numpy as np, soundfile as sf
from vosk import Model, KaldiRecognizer, SetLogLevel

HERE = os.path.dirname(os.path.abspath(__file__))
POS = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "pos")
MAX_OK = float(sys.argv[2]) if len(sys.argv) > 2 else 0.4
GRAMMAR = json.dumps(["ok google", "okay google", "hey google", "[unk]"])
FRAME = 960  # samples: 60 ms, the app's frame


def fires(res, threshold=0.9):
    w = res.get("result", [])
    if len(w) < 2 or w[1]["word"] != "google" or w[0]["word"] not in ("ok", "okay", "hey"):
        return None
    first = min(1.0, 2 * w[0]["conf"]) if w[0]["word"] != "hey" else w[0]["conf"]
    return w[1]["end"] if min(first, w[1]["conf"]) >= threshold else None


SetLogLevel(-1)
model = Model(os.path.join(HERE, "model_nogr"))
by_cond = defaultdict(list)
for path in sorted(glob.glob(os.path.join(POS, "*.wav"))):
    a, sr = sf.read(path, dtype="int16")
    rec = KaldiRecognizer(model, sr, GRAMMAR)
    rec.SetWords(True)
    for i in range(0, len(a), FRAME):
        if rec.AcceptWaveform(a[i:i + FRAME].tobytes()):
            end = fires(json.loads(rec.Result()))
            if end is not None:
                name = os.path.basename(path)
                cond = ("cmd" if "_cmd" in name else "phrase") + "/" + name.split("__snr")[1][:-4]
                by_cond[cond].append((i + FRAME) / sr - end)
                break

allv = []
for cond, v in sorted(by_cond.items()):
    allv += v
    print(f"{cond:14} n={len(v):3} median {statistics.median(v):.2f}s  p90 {np.percentile(v, 90):.2f}s  max {max(v):.2f}s")
med = statistics.median(allv)
print(f"ALL n={len(allv)} median {med:.2f}s -> {'RED' if med > MAX_OK else 'GREEN'} (limit {MAX_OK}s)")
sys.exit(1 if med > MAX_OK else 0)
