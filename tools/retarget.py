"""CC0 の Quaternius Universal Animation Library 2 の剣の振りを機体の上半身へ写し、tools/sword_ual2.json を書く。
使い方: python tools/retarget.py <UAL2_Standard.glb>（出力だけをリポジトリに置く。make_anims.py が読む）"""
import json, math, struct, sys
from pathlib import Path
import preview as P

HIT, END, STEP = 0.45, 0.8, 0.025  # HIT は GrauwolfEntity.PUNCH_HIT_TICK と合わせる
WRIST = -40  # 腕を前に出した時に刃先が前を向く角度
CLIPS = {"slash": ["Sword_Regular_A", "Sword_Regular_A_Rec"], "slash_back": ["Sword_Regular_B", "Sword_Regular_B_Rec"],
         "stab": ["Sword_Regular_C"]}

raw = Path(sys.argv[1]).read_bytes()
n = struct.unpack("<I", raw[12:16])[0]
G, BIN = json.loads(raw[20:20 + n]), raw[28 + n:]
NODE = {v.get("name"): i for i, v in enumerate(G["nodes"])}
PARENT = {c: i for i, v in enumerate(G["nodes"]) for c in v.get("children", [])}


def accessor(i):
    a = G["accessors"][i]
    view = G["bufferViews"][a["bufferView"]]
    width = {"SCALAR": 1, "VEC3": 3, "VEC4": 4}[a["type"]]
    assert a["componentType"] == 5126
    stride = view.get("byteStride", 4 * width)
    start = view.get("byteOffset", 0) + a.get("byteOffset", 0)
    return [struct.unpack_from(f"<{width}f", BIN, start + k * stride) for k in range(a["count"])]


def clip(name):
    a = next(a for a in G["animations"] if a["name"] == name)
    tracks = {}
    for c in a["channels"]:
        s = a["samplers"][c["sampler"]]
        tracks[c["target"]["node"], c["target"]["path"]] = ([t[0] for t in accessor(s["input"])], accessor(s["output"]))
    return tracks, max(t[0][-1] for t in tracks.values())


def sample(track, t):
    ts, vs = track
    i = next((k for k in range(len(ts)) if ts[k] >= t), len(ts) - 1)
    if i == 0 or ts[i] <= t:
        return vs[i]
    u = (t - ts[i - 1]) / (ts[i] - ts[i - 1])
    a, b = vs[i - 1], vs[i]
    if len(a) == 4 and sum(x * y for x, y in zip(a, b)) < 0:
        b = [-x for x in b]
    return [x + (y - x) * u for x, y in zip(a, b)]


def turn(q, v):
    l = math.sqrt(sum(c * c for c in q))
    x, y, z, w = (c / l for c in q)
    tx, ty, tz = 2 * (y * v[2] - z * v[1]), 2 * (z * v[0] - x * v[2]), 2 * (x * v[1] - y * v[0])
    return [v[0] + w * tx + y * tz - z * ty, v[1] + w * ty + z * tx - x * tz, v[2] + w * tz + x * ty - y * tx]


def position(tracks, name, t):
    p, i = [0.0, 0.0, 0.0], NODE[name]
    while i is not None:
        node = G["nodes"][i]
        get = lambda path, key, default: sample(tracks[i, path], t) if (i, path) in tracks else node.get(key, default)
        scale = get("scale", "scale", [1, 1, 1])
        p = turn(get("rotation", "rotation", [0, 0, 0, 1]), [c * s for c, s in zip(p, scale)])
        p = [c + o for c, o in zip(p, get("translation", "translation", [0, 0, 0]))]
        i = PARENT.get(i)
    return p


def unit(a, b):
    d = [y - x for x, y in zip(a, b)]
    l = math.sqrt(sum(c * c for c in d))
    return [c / l for c in d]


def source(tracks, t):
    """元の骨の向きを (右, 上, 前) で返す。glTF の人型は +Z 向きで右手が -X。"""
    at = lambda name: position(tracks, name, t)
    rel = lambda a, b: (lambda d: [-d[0], d[1], d[2]])(unit(at(a), at(b)))
    v = {"spine": rel("pelvis", "neck_01"), "shoulders": rel("upperarm_l", "upperarm_r"),
         "blade": rel("pinky_01_r", "index_01_r")}  # 握った拳の小指側から人差し指側が刃の向き
    for s in "rl":
        v["upper_" + s] = rel("upperarm_" + s, "lowerarm_" + s)
        v["fore_" + s] = rel("lowerarm_" + s, "hand_" + s)
    return v, at("hand_r")


B = P.tree(P.load())
ARMS = (("r", "Rarm", "Lower arm", "hand"), ("l", "Larm", "Lower_arm2", "hand3"))


def posed(lean, twist, name, lower, angles):
    body = [lean, twist, 0]
    o = B[name]["origin"]
    q = P.rotate(o, B["Body"]["origin"], body)
    return {"Body": {"rotation": body},
            name: {"rotation": angles[:3], "position": [q[j] - o[j] for j in range(3)]},
            lower: {"rotation": [angles[3], 0, 0]}}


def directions(pose, name, lower, end):
    at = lambda bone, on: P.to_world(B[bone]["origin"], on, B, pose)
    shoulder, elbow = at(name, B[name]["parent"]), at(lower, name)
    return unit(shoulder, elbow), unit(elbow, at(end, lower))


# 機体の「右」「前」がモデルのどの向きかは、腕を前へ上げて確かめる
RIGHT = 1 if B["Rarm"]["origin"][0] > B["Larm"]["origin"][0] else -1
FRONT = 1 if directions(posed(0, 0, "Rarm", "Lower arm", [90, 0, 0, 0]), "Rarm", "Lower arm", "hand")[0][2] > 0 else -1


def mech(d):
    return [d[0] * RIGHT, d[1], d[2] * FRONT]


def fit(lean, twist, name, lower, end, goal, start):
    """肩 3 軸と肘を、上腕と前腕の向きが元と合うように座標降下で解く。"""
    def error(a):
        got = directions(posed(lean, twist, name, lower, a), name, lower, end)
        miss = sum((x - y) ** 2 for g, w in zip(got, goal) for x, y in zip(g, mech(w)))
        return miss + sum(((x - y) / 300) ** 2 for x, y in zip(a, start))  # 前のコマから飛ばないように

    limits = [(-60, 190), (-110, 110), (-60, 60), (-35, 130)]
    # 別の構えから解き直すのは最初だけ。途中で解が飛ぶと腕と剣が軸回りに回って見える
    if any(start):
        return descend(error, start, limits)
    seeds = [start, [90, 0, 0, 30], [45, 70, 0, 30], [45, -70, 0, 30], [150, 0, 0, 30]]
    return min((descend(error, s, limits) for s in seeds), key=error)


def descend(error, start, limits):
    best, score, step = list(start), error(start), 32.0
    while step > 0.5:
        moved = False
        for i in range(4):
            for delta in (step, -step):
                trial = list(best)
                trial[i] = max(limits[i][0], min(limits[i][1], trial[i] + delta))
                e = error(trial)
                if e < score:
                    best, score, moved = trial, e, True
        if not moved:
            step /= 2
    return best


def retarget(names):
    parts = [clip(c) for c in names]
    total = sum(length for _, length in parts)

    def at(t):
        for tracks, length in parts:
            if t <= length or tracks is parts[-1][0]:
                return source(tracks, min(t, length))
            t -= length

    # 打撃は 1 本目で右手が一番速い瞬間。速さがその 3 割を超えている間を「振り」とする
    first = parts[0][1]
    times = [i / 60 for i in range(int(first * 60) + 1)]
    hands = [at(t)[1] for t in times]
    speed = [0] + [math.dist(hands[i], hands[i - 1]) for i in range(1, len(times))]
    peak = max(range(len(times)), key=speed.__getitem__)
    lo = hi = peak
    while lo > 0 and speed[lo - 1] > 0.3 * speed[peak]:
        lo -= 1
    while hi < len(times) - 1 and speed[hi + 1] > 0.3 * speed[peak]:
        hi += 1
    start, hit, stop = times[lo], times[peak], times[hi]
    # 緩急: ゆっくり振りかぶる → 一瞬タメる → 一気に振る → 振り抜いた形で止める → 戻す
    warp = [(0, 0), (0.3, start), (0.36, start), (HIT, hit), (0.5, stop), (0.66, stop + 0.05), (END, total)]

    def when(t):
        for (t0, s0), (t1, s1) in zip(warp, warp[1:]):
            if t <= t1:
                return s0 + (s1 - s0) * (t - t0) / (t1 - t0)
        return total

    frames, last = [], {"r": [0, 0, 0, 0], "l": [0, 0, 0, 0]}
    for t, _ in warp:  # 要所の構えだけを写し、間は make_anims の補間に任せる（コマごとに写すと解が揺れる）
        v = at(when(t))[0]
        core = at(when(min(END, t + 0.05)))[0]  # 胴は腕より少し先に回して、振りを腰から引っ張る
        fade = min(1, t / 0.15, (END - t) / 0.2)  # 始めと終わりは機体の素立ちにつなぐ
        lean = -math.degrees(math.asin(max(-1, min(1, core["spine"][2])))) * fade
        twist = math.degrees(math.atan2(core["shoulders"][2], core["shoulders"][0])) * fade
        lean, twist = max(-25, min(12, lean)), max(-50, min(50, twist))
        pose = {}
        for s, name, lower, end in ARMS:
            if s == "l":  # 空いた左腕は胸の前に固定して、軸をぶらさない
                pose.update(posed(lean, twist, name, lower, [a * fade for a in (lean + 30, twist, 0, 90)]))
                continue
            last[s] = fit(lean, twist, name, lower, end, (v["upper_" + s], v["fore_" + s]), last[s])
            angles = [a * fade for a in last[s]]
            pose.update(posed(lean, twist, name, lower, angles))
        # 剣は握ったまま回さない。振りの間は手首を固定し、刃の軌道は腕と胴だけで作る
        pose["hand"] = {"rotation": [WRIST * min(1, t / 0.15, (END - t) / 0.2), 0, 0]}
        frames.append((round(t, 3), pose))
    print(names[0], "len", round(total, 2), "hit", round(hit, 2))
    for t, v in [(t, at(t)[0]) for t in (0, hit / 2, hit, min(total, hit + 0.2))]:
        print("  t=%.2f upper_r" % t, [round(c, 1) for c in v["upper_r"]], "blade", [round(c, 1) for c in v["blade"]])
    return frames


out = {name: retarget(clips) for name, clips in CLIPS.items()}
Path(__file__).with_name("sword_ual2.json").write_text(json.dumps(out, separators=(",", ":")), encoding="utf-8")
for name, frames in out.items():  # 腕の角度がコマの間で飛んでいないかを見る
    jump = max(abs(x - y) for (_, p), (_, q) in zip(frames, frames[1:]) for x, y in zip(p["Rarm"]["rotation"], q["Rarm"]["rotation"]))
    print(name, "max arm step", round(jump))
