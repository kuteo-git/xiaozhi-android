"""Final-only wake rule vs. early finalization on a partial, on the same clips the rule was chosen with.

early: once a partial result opens with "<ok|okay|hey> google" for K frames in a row, force
FinalResult() and apply the same confidence rule. Reports detection, latency after "google"
ends, and false wakes per hour.  python early.py [K...]
A rule "earlyK@T" also takes a confidence threshold T (default 0.9). Six workers: the Mac also
serves the house's speech recognition and TTS, which a ten-worker run starved.
"""
import json, os, statistics, sys
from collections import defaultdict
from multiprocessing import Pool
import numpy as np
KS = [int(k) for k in sys.argv[1:] if k.isdigit()] or [1, 2]
sys.argv = [sys.argv[0], "model_nogr", os.path.join(os.path.dirname(os.path.abspath(__file__)), "pos")] + [str(k) for k in KS]
import evalg
from evalg import load, sets
from vosk import Model, KaldiRecognizer, SetLogLevel

GRAMMAR = json.dumps(["ok google", "okay google", "hey google", "[unk]"])
FRAME = 960
RULES = ["final"] + [f"early{k}" for k in KS]
_m = None


def fires(res, threshold=0.9):
    w = res.get("result", [])
    if len(w) < 2 or w[1]["word"] != "google" or w[0]["word"] not in ("ok", "okay", "hey"):
        return None
    first = min(1.0, 2 * w[0]["conf"]) if w[0]["word"] != "hey" else w[0]["conf"]
    return w[1]["end"] if min(first, w[1]["conf"]) >= threshold else None


def opens_with_phrase(partial):
    p = partial.split()
    return len(p) >= 2 and p[0] in ("ok", "okay", "hey") and p[1] == "google"


def run_rule(a, rule):
    """(audio second at which it fired, google end) for each firing."""
    rec = KaldiRecognizer(_m, 16000, GRAMMAR); rec.SetWords(True)
    name, _, th = rule.partition("@")
    th = float(th) if th else 0.9
    k = int(name[5:]) if name.startswith("early") else 0
    streak, out = 0, []
    for i in range(0, len(a), FRAME):
        t = (i + FRAME) / 16000
        if rec.AcceptWaveform(a[i:i + FRAME].tobytes()):
            res = json.loads(rec.Result()); streak = 0
        elif k:
            streak = streak + 1 if opens_with_phrase(json.loads(rec.PartialResult()).get("partial", "")) else 0
            if streak < k:
                continue
            res = json.loads(rec.FinalResult()); streak = 0
        else:
            continue
        end = fires(res, th)
        if end is not None:
            out.append((t, end))
    return out


def job(path):
    global _m
    if _m is None:
        SetLogLevel(-1); _m = Model(os.path.join(os.path.dirname(os.path.abspath(__file__)), "model_nogr"))
    a = load(path)
    return path, len(a) / 16000, {r: run_rule(a, r) for r in RULES}


if __name__ == "__main__":
    S = sets()
    allf = [f for v in S.values() for f in v]
    with Pool(6) as p:
        R = {r[0]: r[1:] for r in p.imap_unordered(job, allf, chunksize=4)}
    for rule in RULES:
        lat, det = defaultdict(list), defaultdict(lambda: [0, 0])
        for f in S["pos"]:
            n = os.path.basename(f); g = ("vi" if "_vi" in n else "en") + "/" + n.split("snr")[1][:-4]
            hits = R[f][1][rule]; det[g][1] += 1
            if hits:
                det[g][0] += 1
                ref = R[f][1]["final"]
                if ref: lat[g].append(hits[0][0] - ref[0][1])
        fw, hours = 0, 0.0
        per = {}
        for k, v in S.items():
            if k == "pos": continue
            h = sum(R[f][0] for f in v) / 3600; n = sum(len(R[f][1][rule]) for f in v)
            fw += n; hours += h; per[k] = round(n / h, 1) if h else 0
        L = [x for v in lat.values() for x in v]
        print(f"== {rule}: latency median {statistics.median(L):.2f}s p90 {np.percentile(L, 90):.2f}s | detect " + " ".join(f"{g} {a}/{b}" for g, (a, b) in sorted(det.items()))
              + f" | false wakes {fw / hours:.1f}/h over {hours:.1f} h {per}", flush=True)
    json.dump({f: v for f, v in R.items()}, open("early_res.json", "w"))
