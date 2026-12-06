import json, sys
from multiprocessing import Pool
from vosk import Model, KaldiRecognizer, SetLogLevel
import evalg
from evalg import load, GRAMMAR
_m = None
def run(path):
    global _m
    if _m is None:
        SetLogLevel(-1); _m = Model("model_nogr")
    r = KaldiRecognizer(_m, 16000, json.dumps(GRAMMAR)); r.SetWords(True)
    a = load(path); out = []
    for i in range(0, len(a), 960):
        if r.AcceptWaveform(a[i:i + 960].tobytes()):
            out.append(json.loads(r.Result()).get("result", []))
    out.append(json.loads(r.FinalResult()).get("result", []))
    return path, len(a) / 16000, [o for o in out if o]
if __name__ == "__main__":
    sys.argv = ["x", "model_nogr", "pos"]
    S = evalg.sets()
    allf = [f for v in S.values() for f in v]
    with Pool(8) as p:
        res = {r[0]: r[1:] for r in p.map(run, allf, chunksize=8)}
    json.dump({k: [[f, *res[f]] for f in v] for k, v in S.items()}, open("res_words.json", "w"))
    print("done", len(allf))
