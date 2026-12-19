"""アニメの初版を art/ の bbmodel に書き込む（脚は IK で足裏を接地させる）。
以後の手直しは Blockbench で行い tools/bb2geo.py だけを実行する。--force は手直しを上書きする。"""
import json, math, sys, uuid
import preview as P

bb = P.load()
if bb.get("animations") and "--force" not in sys.argv:
    sys.exit("アニメが既にあります。作り直すなら --force")

# 操作部（cockpit）は作者の構成どおり上ハッチと一緒に開く
B = P.tree(bb)
if B["cockpit"]["parent"] == "Body":
    nodes = {}

    def index(n):
        if not isinstance(n, str):
            nodes[n["uuid"]] = n
            for c in n["children"]:
                index(c)

    for top in bb["outliner"]:
        index(top)
    body = nodes[B["Body"]["uuid"]]["children"]
    cockpit = next(c for c in body if not isinstance(c, str) and c["uuid"] == B["cockpit"]["uuid"])
    body.remove(cockpit)
    nodes[B["hatch"]["uuid"]]["children"].append(cockpit)
    B = P.tree(bb)

ROOT = "k7_grauwolf"
LEGS = {"R": ("Thigh", "shin", "foot"), "L": ("Thigh2", "shin2", "foot2")}
ARMS = ("Rarm", "Larm")
ANKLE = {s: P.to_world(B[f]["origin"], B[f]["parent"], B, {}) for s, (_, _, f) in LEGS.items()}


def rx(v):
    return {"rotation": [v, 0, 0]}


def solve_leg(pose, side, dy, dz, guess):
    """足首を静止位置 + (dy, dz) に置く股と膝の角度（減衰ニュートン法）"""
    thigh, shin, foot = LEGS[side]
    target = (ANKLE[side][1] + dy, ANKLE[side][2] + dz)

    def err(a, b):
        p = P.to_world(B[foot]["origin"], shin, B, {**pose, thigh: rx(a), shin: rx(b)})
        return p[1] - target[0], p[2] - target[1]

    a, b = guess
    for _ in range(60):
        e = err(a, b)
        if math.hypot(*e) < 0.05:
            break
        ja = [(n - o) / 0.1 for n, o in zip(err(a + 0.1, b), e)]
        jb = [(n - o) / 0.1 for n, o in zip(err(a, b + 0.1), e)]
        h11 = sum(v * v for v in ja) + 0.01
        h22 = sum(v * v for v in jb) + 0.01
        h12 = sum(i * j for i, j in zip(ja, jb))
        g1 = sum(i * j for i, j in zip(ja, e))
        g2 = sum(i * j for i, j in zip(jb, e))
        det = h11 * h22 - h12 * h12
        a -= max(-8, min(8, (h22 * g1 - h12 * g2) / det))
        b -= max(-8, min(8, (h11 * g2 - h12 * g1) / det))
    return a, b, math.hypot(*err(a, b))


def frame(drop=0, lean=0, sway=0, roll=0, feet=None, arm=(0, 0), hatch=0, bottom=0, toe=(0, 0), k=0.0):
    """1 コマ分の姿勢。feet は左右の足首のずれ (上, 後ろ)、drop は腰を下げる量(px)"""
    feet = feet or ((0, 0), (0, 0))
    pose = {ROOT: {"position": [sway, -drop, 0]}, "Body": {"rotation": [lean, 0, roll]},
            "hatch": rx(hatch), "Bottomhatch": rx(bottom)}
    for i, side in enumerate("RL"):
        # 静止姿勢はほぼ伸び切っているので、膝を後ろへ曲げる解を初期値にする
        a, b, e = solve_leg({ROOT: pose[ROOT]}, side, *feet[i], (-20, 35))
        assert e < 1.5, f"足が届かない {side} drop={drop} feet={feet[i]} err={e:.1f}"
        thigh, shin, foot = LEGS[side]
        t = toe[i]
        if side == "R" and k:  # 膝をつく脚は IK では表せないので、片膝の角度へ混ぜる
            a, b, t = a + (KNEEL[0] - a) * k, b + (KNEEL[1] - b) * k, t + (BACK_TOE - t) * k
            for _ in range(40):  # 途中の姿勢が地面に潜らないよう、すねを後ろへ逃がす
                trial = {**pose, thigh: rx(a), shin: rx(b), foot: rx(-a - b + t)}
                if lowest(trial, SHANK + FOOT) > -1:
                    break
                b -= 2
        pose[thigh], pose[shin], pose[foot] = rx(a), rx(b), rx(-a - b + t)
    body = B["Body"]["origin"]
    for i, name in enumerate(ARMS):  # 腕は Body の子ではないので、肩の移動をここで追わせる
        o = B[name]["origin"]
        q = P.rotate(o, body, [lean, 0, roll])
        pose[name] = {"rotation": [lean + arm[i], 0, roll], "position": [q[j] - o[j] for j in range(3)]}
    return pose


def animation(name, loop, length, frames):
    """frames: [(時刻, 姿勢)]。キーは Blockbench の符号で書く"""
    animators = {}
    for t, pose in frames:
        for bone, channels in pose.items():
            for channel, v in channels.items():
                k = [-v[0], -v[1], v[2]] if channel == "rotation" else [-v[0], v[1], v[2]]
                a = animators.setdefault(B[bone]["uuid"], {"name": bone, "type": "bone", "keyframes": []})
                a["keyframes"].append({"channel": channel, "uuid": str(uuid.uuid4()), "time": round(t, 3),
                                       "interpolation": "linear", "color": -1,
                                       "data_points": [{c: round(k[i], 3) + 0.0 for i, c in enumerate("xyz")}]})
    return {"uuid": str(uuid.uuid4()), "name": name, "loop": loop, "override": False, "length": length,
            "snapping": 20, "animators": animators}


def smooth(x):
    x = max(0.0, min(1.0, x))
    return x * x * (3 - 2 * x)


def track(t, keys):
    """[(時刻, 値)] を緩急つきで補間"""
    if t <= keys[0][0]:
        return keys[0][1]
    for (t0, v0), (t1, v1) in zip(keys, keys[1:]):
        if t <= t1:
            return v0 + (v1 - v0) * smooth((t - t0) / (t1 - t0))
    return keys[-1][1]


def timeline(length, step, **tracks):
    out = []
    for i in range(round(length / step) + 1):
        t = i * step
        v = {k: track(t, keys) for k, keys in tracks.items()}
        tuck, back = v.pop("tuck", 0), v.pop("back", 0)
        if "arm" in v:
            v["arm"] = (v["arm"], v["arm"])
        out.append((t, frame(feet=((tuck, back), (tuck, back)), **v)))
    return out


LEAN, OPEN, LOW = -10, 70, -75  # 前傾、上ハッチ、下ハッチ
FRONT_FOOT, THIGH_KNEEL, BACK_TOE = -15, -48, 40  # 左足を前へ、右の腿は膝が真下を向くまで後ろへ
el = {e["uuid"]: e for e in bb["elements"]}
SHANK = ["shin", "bone9"]
FOOT = ["foot", "bone", "bone2", "bone3", "bone4"]


def lowest(pose, names):
    return min(P.to_world(P.rotate([e["to" if m >> i & 1 else "from"][i] for i in range(3)],
                                   e.get("origin", [0, 0, 0]), e.get("rotation", [0, 0, 0])), n, B, pose)[1]
               for n in names for c in B[n]["cubes"] for e in [el[c]] for m in range(8))


# 膝が地面に付く腰の高さと、すね・爪先が後ろの地面に付く角度を形状から求める
CROUCH = lowest({"Thigh": rx(THIGH_KNEEL)}, ["bone5", "bone8", "bone6", "bone7"])


def back_leg(b):
    pose = {ROOT: {"position": [0, -CROUCH, 0]}, "Thigh": rx(THIGH_KNEEL), "shin": rx(b),
            "foot": rx(-THIGH_KNEEL - b + BACK_TOE)}
    ankle = P.to_world(B["foot"]["origin"], "shin", B, pose)
    return abs(lowest(pose, SHANK + FOOT)), -ankle[2]


fits = [b for b in range(-120, 121) if back_leg(b)[0] < 2.5] or [min(range(-120, 121), key=lambda b: back_leg(b)[0])]
KNEEL = (THIGH_KNEEL, min(fits, key=lambda b: back_leg(b)[1]))  # すねが一番後ろへ伸びる解
print("kneel drop", round(CROUCH, 1), "angles", KNEEL, "ground error", round(back_leg(KNEEL[1])[0], 1))


def kneel(length, step, k, **tracks):
    """k: 0 = 直立、1 = 片膝。足は持ち上げて踏み替える"""
    out = []
    for i in range(round(length / step) + 1):
        t = i * step
        v = {n: track(t, keys) for n, keys in tracks.items()}
        a = track(t, k)
        hop = 7 * math.sin(math.pi * max(0, min(1, a)))
        arm = v.pop("arm", 0)
        out.append((t, frame(drop=CROUCH * a + v.pop("dip", 0), lean=LEAN * a + v.pop("lean", 0),
                             feet=((hop, 0), (hop, FRONT_FOOT * a)), k=a, arm=(arm * a, -2 * arm * a), **v)))
    return out


# 召喚・降車: 予備動作でわずかに浮き、右膝から重く落ちて 1 度沈み直してからハッチが開く
crouch = kneel(3.0, 0.15, [(0, 0), (0.3, 0), (1.5, 1)],
               dip=[(0, 0), (0.25, -0.5), (0.5, 0), (1.35, 0), (1.55, 2), (1.8, -0.5), (2.1, 0)],
               lean=[(0, 0), (0.3, 1), (1.6, -4), (2.1, 0)],
               arm=[(0, 10)],
               hatch=[(1.65, 0), (2.55, OPEN + 3), (3.0, OPEN)],
               bottom=[(1.8, 0), (2.7, LOW - 4), (3.0, LOW)])
# 搭乗: ハッチを閉じ切ってから、膝を地面から引き抜くように立ち上がる
stand = kneel(3.0, 0.15, [(0, 1), (1.05, 1), (2.6, 0)],
              dip=[(0, 0), (0.9, 0), (1.15, 1.5), (1.4, 0), (2.55, -0.5), (2.75, 1.5), (3.0, 0)],
              lean=[(0, 0), (0.9, 0), (1.5, -7), (2.6, 2), (3.0, 0)],
              arm=[(0, 10)],
              hatch=[(0, OPEN), (0.7, -2), (0.85, 0)],
              bottom=[(0, LOW), (0.9, 3), (1.05, 0)])
# 無人待機: 片膝のまま、油圧がゆっくり抜けて戻る
empty = kneel(6.0, 1.5, [(0, 1)],
              dip=[(0, 0), (1.5, 0.1), (3.0, 0.6), (4.5, 0.1), (6.0, 0)],
              arm=[(0, 10)], hatch=[(0, OPEN)], bottom=[(0, LOW)])


def gait(length, stride, lift, duty, drop, bob, lean, sway, roll, swing, keys=20):
    def foot(p):
        if p < duty:  # 接地: 前(-z)から後ろへ等速
            return 0, -stride + 2 * stride * p / duty, 0
        s = (p - duty) / (1 - duty)
        h = math.sin(math.pi * s)
        return lift * h ** 0.8, stride - 2 * stride * smooth(s), 18 * math.sin(2 * math.pi * s)

    out = []
    for i in range(keys + 1):
        p = (i % keys) / keys
        r, l = foot(p), foot((p + 0.5) % 1)
        weight = math.cos(4 * math.pi * (p - 0.1))  # 着地直後に一番沈む
        side = math.cos(2 * math.pi * (p - duty / 2))  # 接地脚の側へ重心を寄せる
        out.append((length * i / keys, frame(
            drop=drop + bob * weight, lean=lean - 1.5 * weight, sway=sway * side, roll=-roll * side,
            feet=(r[:2], l[:2]), toe=(r[2], l[2]),
            arm=(swing * math.cos(2 * math.pi * p), -swing * math.cos(2 * math.pi * p)))))
    return out


# 操縦中の Shift: 足を着けたまま腰を落として低く構える
sneak = [(t, frame(drop=20, lean=-7, arm=(12, 12))) for t in (0, 0.5)]
sneak_walk = gait(1.6, stride=14, lift=7, duty=0.6, drop=20, bob=1.2, lean=-7, sway=2.5, roll=1.5, swing=5)
walk = gait(1.5, stride=18, lift=10, duty=0.6, drop=7, bob=2.2, lean=-3, sway=2.5, roll=2, swing=9)
dash = gait(1.0, stride=23, lift=17, duty=0.42, drop=11, bob=3.5, lean=-13, sway=1.5, roll=2, swing=20)
# ジャンプ: 0.4 秒深く沈んで（ゲーム側もここで離陸）、脚を伸ばし、空中で畳んで保持
jump = timeline(1.2, 0.1,
                drop=[(0, 0), (0.35, 20), (0.6, 0), (1.2, 4)],
                lean=[(0, 0), (0.35, -12), (0.6, -2), (1.2, -5)],
                arm=[(0, 0), (0.35, 22), (0.6, -16), (1.2, -8)],
                tuck=[(0.45, 0), (1.0, 16)],
                back=[(0.45, 0), (0.6, 5), (1.0, 3)])
land = timeline(1.0, 0.1,
                drop=[(0, 4), (0.2, 24), (0.55, 6), (0.75, 8), (1.0, 0)],
                lean=[(0, -5), (0.25, -16), (0.7, 1), (1.0, 0)],
                arm=[(0, -8), (0.25, 18), (1.0, 0)],
                tuck=[(0, 8), (0.1, 0)])

bb["animations"] = [animation("crouch", "hold", 3.0, crouch), animation("idle_empty", "loop", 6.0, empty),
                    animation("stand_up", "hold", 3.0, stand), animation("walk", "loop", 1.5, walk),
                    animation("dash", "loop", 1.0, dash), animation("jump", "hold", 1.2, jump),
                    animation("land", "once", 1.0, land),
                    animation("sneak", "hold", 0.5, sneak), animation("sneak_walk", "loop", 1.6, sneak_walk)]
P.BB.write_text(json.dumps(bb, separators=(",", ":"), ensure_ascii=False), encoding="utf-8")
print("ok", [a["name"] for a in bb["animations"]])
