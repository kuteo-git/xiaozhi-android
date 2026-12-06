import glob, json, os, random, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
from vosk import Model, KaldiRecognizer, SetLogLevel

MODEL = sys.argv[1] if len(sys.argv) > 1 else "model_nogr"
GRAMMAR = ["ok google", "okay google", "hey google", "[unk]"]
PHRASES = [g.split() for g in GRAMMAR if g != "[unk]"]
D = "/Volumes/Data2/git/robot-esp32/services/wakeword_training/data"
_model = None


def load(path):
    a, sr = sf.read(path, dtype="int16")
    if a.ndim > 1:
        a = a[:, 0]
    if sr != 16000:
        x = np.interp(np.arange(0, len(a), sr / 16000), np.arange(len(a)), a.astype(np.float32))
        a = x.astype(np.int16)
    return a


def phrase_scores(words):
    seq = [w["word"] for w in words]
    out = []
    for p in PHRASES:
        for i in range(len(seq) - len(p) + 1):
            if seq[i:i + len(p)] == p:
                out.append(words[i + len(p) - 1]["conf"])
    return out


def run(path):
    global _model
    if _model is None:
        SetLogLevel(-1)
        _model = Model(MODEL)
    rec = KaldiRecognizer(_model, 16000, json.dumps(GRAMMAR))
    rec.SetWords(True)
    a = load(path)
    best, partial = -1.0, False
    for i in range(0, len(a), 1600):
        if rec.AcceptWaveform(a[i:i + 1600].tobytes()):
            best = max([best] + phrase_scores(json.loads(rec.Result()).get("result", [])))
        else:
            t = json.loads(rec.PartialResult()).get("partial", "")
            partial |= any(" ".join(p) in t for p in PHRASES)
    best = max([best] + phrase_scores(json.loads(rec.FinalResult()).get("result", [])))
    return path, len(a) / 16000, best, partial


def sets():
    random.seed(1)
    neg = {
        "vi_speech_real": glob.glob(f"{D}/real_eval/neg_vi_speech/**/*.wav", recursive=True),
        "vi_real": glob.glob(f"{D}/real_eval/neg_real*/**/*.wav", recursive=True),
        "nabi_hard": glob.glob(f"{D}/real_eval/neg_nabi_hard/**/*.wav", recursive=True),
        "env": glob.glob(f"{D}/real_eval/neg_env*/**/*.wav", recursive=True),
        "vi_tts": random.sample(glob.glob(f"{D}/negative_vi/vi_speech/*.wav") + glob.glob(f"{D}/negative_vi/generic/*.wav"), 1500),
        "vi_real_env": glob.glob(f"{D}/negative_vi/real_env_neg/*.wav"),
        "robot_voice": glob.glob(f"{D}/negative_vi/robot_voice/*.wav"),
        "music": glob.glob(f"{D}/fma_16k/**/*.wav", recursive=True),
        "audioset": glob.glob(f"{D}/audioset_16k/**/*.wav", recursive=True),
    }
    return {"pos": sorted(glob.glob(sys.argv[2] + "/*.wav")), **neg}


if __name__ == "__main__":
    S = sets()
    allf = [f for v in S.values() for f in v]
    with Pool(8) as p:
        res = {r[0]: r[1:] for r in p.map(run, allf, chunksize=8)}
    json.dump({k: [[f, *res[f]] for f in v] for k, v in S.items()}, open(sys.argv[3], "w"))
    for k, v in S.items():
        print(k, len(v), "clips", round(sum(res[f][0] for f in v) / 3600, 3), "h")
