import json, collections
R = json.load(open("res_words.json"))
FIRST = {"ok", "okay", "hey"}
def score(words, at_start):
    best = -1.0
    for i in range(len(words) - 1):
        a, b = words[i], words[i + 1]
        if a["word"] in FIRST and b["word"] == "google":
            if at_start and i > 0: continue
            first = min(1.0, a["conf"] * 2) if a["word"] in ("ok", "okay") else a["conf"]
            best = max(best, min(first, b["conf"]))
    return best
def clip_score(results, at_start):
    return max([-1.0] + [score(w, at_start) for w in results])
ths = [0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 0.99]
for at_start in (False, True):
    print(f"\n=== rule: min(first*, google){' + phrase starts the utterance' if at_start else ''}")
    groups = collections.defaultdict(list)
    for f, d, res in R["pos"]:
        n = f.split("/")[-1]; k = n.split("__")[0]
        g = ("vi_cmd" if "cmd" in k else "vi" if "vi" in k else "en") + "/" + n.split("snr")[1][:-4]
        groups[g].append(clip_score(res, at_start))
    print("detect".ljust(14), " ".join(f"{t:>5}" for t in ths))
    for g in sorted(groups):
        v = groups[g]; print(g.ljust(14), " ".join(f"{sum(s >= t for s in v)/len(v):5.2f}" for t in ths))
    tot_h = 0; tot = collections.Counter()
    print("false/h".ljust(14), " ".join(f"{t:>5}" for t in ths))
    for k, v in R.items():
        if k == "pos": continue
        h = sum(x[1] for x in v) / 3600; tot_h += h
        c = [sum(clip_score(x[2], at_start) >= t for x in v) for t in ths]
        for t, n in zip(ths, c): tot[t] += n
        if h > 0.1: print(k.ljust(14), " ".join(f"{n/h:5.1f}" for n in c))
    print("ALL".ljust(14), " ".join(f"{tot[t]/tot_h:5.1f}" for t in ths), f"({tot_h:.1f} h)")
