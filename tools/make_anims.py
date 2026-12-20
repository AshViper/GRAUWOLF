"""アニメの初版を art/ の bbmodel に書き込む（脚は IK で足裏を接地させる）。
以後の手直しは Blockbench で行い tools/bb2geo.py だけを実行する。--force は手直しを上書きする。"""
import json, math, sys, uuid
import preview as P

bb = P.load()
ONLY = sys.argv[sys.argv.index("--only") + 1] if "--only" in sys.argv else None  # その曲だけ差し替える
if bb.get("animations") and "--force" not in sys.argv and not ONLY:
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
            for _ in range(320):  # 途中の姿勢が地面に潜らないよう、すねを後ろへ逃がす
                trial = {**pose, thigh: rx(a), shin: rx(b), foot: rx(-a - b + t)}
                if lowest(trial, SHANK + FOOT) > -1:
                    break
                b -= 0.25
        pose[thigh], pose[shin], pose[foot] = rx(a), rx(b), rx(-a - b + t)
    body = B["Body"]["origin"]
    for i, name in enumerate(ARMS):  # 腕は Body の子ではないので、肩の移動をここで追わせる
        o = B[name]["origin"]
        q = P.rotate(o, body, [lean, 0, roll])
        pose[name] = {"rotation": [lean + arm[i], 0, roll], "position": [q[j] - o[j] for j in range(3)]}
    return pose


def resample(keys, length, loop, step=0.025):
    """折れ線のキーを行き過ぎない 3 次曲線（単調 Hermite）で細かく打ち直す。loop は端もつなぐ"""
    if len(keys) < 3:
        return keys
    ts, vs = [t for t, _ in keys], [v for _, v in keys]
    if loop:  # 最後のキーは最初と同じ姿勢
        ts = [ts[-2] - length] + ts + [length + ts[1]]
        vs = [vs[-2]] + vs + [vs[1]]
    d = [(b - a) / (t1 - t0) for a, b, t0, t1 in zip(vs, vs[1:], ts, ts[1:])]
    m = [0.0] + [2 * p * q / (p + q) if p * q > 0 else 0.0 for p, q in zip(d, d[1:])] + [0.0]
    out, i = [], 0
    for n in range(math.ceil(length / step) + 1):
        t = min(n * step, length)
        while i < len(ts) - 2 and t > ts[i + 1]:
            i += 1
        h = ts[i + 1] - ts[i]
        u = max(0.0, min(1.0, (t - ts[i]) / h))
        out.append((t, (2 * u**3 - 3 * u**2 + 1) * vs[i] + (u**3 - 2 * u**2 + u) * h * m[i]
                    + (3 * u**2 - 2 * u**3) * vs[i + 1] + (u**3 - u**2) * h * m[i + 1]))
    return out


assert all(0 <= v <= 1 for _, v in resample([(0, 0), (0.1, 0), (0.2, 1), (0.5, 1)], 0.5, False))


def animation(name, loop, length, frames):
    """frames: [(時刻, 姿勢)]。キーは Blockbench の符号で書く"""
    curves, smoothed = {}, {}
    for t, pose in frames:
        for bone, channels in pose.items():
            for channel, v in channels.items():
                for i in range(3):
                    curves.setdefault((bone, channel, i), []).append((t, v[i]))
    for (bone, channel, i), keys in curves.items():
        for t, v in resample(keys, length, loop == "loop"):
            smoothed.setdefault(t, {}).setdefault(bone, {}).setdefault(channel, [0, 0, 0])[i] = v
    animators = {}
    for t, pose in sorted(smoothed.items()):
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


# 横移動: 脚を前後に振らず、股の左右回転で踏み出して寄せる。d は +1 が右
def strafe(d, length=1.0, stride=12, lift=10, duty=0.6, drop=9, keys=20):
    height = B["Thigh"]["origin"][1] - ANKLE["R"][1]

    def foot(p):
        if p < duty:  # 接地: 進む側から反対側へ等速で流れる
            return d * stride * (1 - 2 * p / duty), 0
        s = (p - duty) / (1 - duty)
        return d * stride * (2 * smooth(s) - 1), lift * math.sin(math.pi * s) ** 0.8

    out = []
    for i in range(keys + 1):
        p = (i % keys) / keys
        feet = foot(p), foot((p + 0.5) % 1)
        pose = frame(drop=drop + 1.8 * math.cos(4 * math.pi * (p - 0.1)), lean=-4, roll=-2 * d,
                     feet=tuple((up, 0) for _, up in feet), arm=(8, 8))
        for side, (x, _) in zip("RL", feet):
            thigh, _, ankle = LEGS[side]
            z = math.degrees(math.asin(x / height))
            pose[thigh]["rotation"][2] = z
            pose[ankle]["rotation"][2] = -z  # 足裏は水平のまま
        out.append((length * i / keys, pose))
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


# ダッシュジャンプ: 前傾のまま短く沈んで蹴り出し、空中は右脚を前へ振り出して左脚を後ろへ流す
def leap():
    keys = dict(drop=[(0, 11), (0.35, 22), (0.6, 2), (1.2, 8)],
                lean=[(0, -13), (0.35, -20), (0.6, -16), (1.2, -10)],
                arm_r=[(0, 0), (0.35, 20), (0.6, -28), (1.2, -20)],
                arm_l=[(0, 0), (0.35, 20), (0.6, 38), (1.2, 26)],
                up_r=[(0.35, 0), (0.6, 8), (0.9, 18)], back_r=[(0, -10), (0.35, -4), (0.6, -14), (1.2, -18)],
                up_l=[(0.35, 0), (0.6, 2), (0.9, 14)], back_l=[(0, 10), (0.35, 6), (0.6, 18), (1.2, 20)])
    out = []
    for i in range(13):
        v = {k: track(i / 10, keys_) for k, keys_ in keys.items()}
        out.append((i / 10, frame(drop=v["drop"], lean=v["lean"], arm=(v["arm_r"], v["arm_l"]),
                                  feet=((v["up_r"], v["back_r"]), (v["up_l"], v["back_l"])))))
    return out


land = timeline(1.0, 0.1,
                drop=[(0, 4), (0.2, 24), (0.55, 6), (0.75, 8), (1.0, 0)],
                lean=[(0, -5), (0.25, -16), (0.7, 1), (1.0, 0)],
                arm=[(0, -8), (0.25, 18), (1.0, 0)],
                tuck=[(0, 8), (0.1, 0)])

# 左クリックのストレート。上半身だけを動かすので、脚は歩きのまま重ねられる
def fist(twist=0, lean=0, r=(0, 0, 0), l=(0, 0, 0)):
    """twist: 胴のひねり(+ で右肩が前)。r / l は (肩の振り上げ, 肘の曲げ, 肩の水平回し)"""
    body = [lean, twist, 0]
    pose = {"Body": {"rotation": body}}
    for name, lower, (up, bend, yaw) in (("Rarm", "Lower arm", r), ("Larm", "Lower_arm2", l)):
        o = B[name]["origin"]
        q = P.rotate(o, B["Body"]["origin"], body)
        pose[name] = {"rotation": [lean + up, twist + yaw, 0], "position": [q[j] - o[j] for j in range(3)]}
        pose[lower] = rx(bend)
    return pose


GUARD = (30, 90, 0)  # 打っていない側の腕は胸の前で構える
punch_right = [(0, fist()), (0.2, fist(-22, 2, r=(-25, 110, 0), l=(40, 80, 0))),
               (0.35, fist(26, -9, r=(92, 4, -10), l=GUARD)), (0.5, fist(24, -8, r=(88, 8, -10), l=GUARD)),
               (0.8, fist())]
punch_left = [(0, fist()), (0.2, fist(22, 2, l=(-25, 110, 0), r=(40, 80, 0))),
              (0.35, fist(-26, -9, l=(92, 4, 10), r=GUARD)), (0.5, fist(-24, -8, l=(88, 8, 10), r=GUARD)),
              (0.8, fist())]


# 近接武器の 3 段: 右から薙ぐ → 左から薙ぐ → 振り下ろし。振りは胴の回転で作り、腕と手首の形はほぼ固定して剣を手の中で回さない
def cut(twist=0, lean=0, r=(0, 0, 0), wrist=-42, roll=0):
    # roll: 腕の軸回りのひねり。45 で刃の面が水平になる（回転は見た目が倍になる）
    return {**fist(twist, lean, r=r, l=GUARD), "hand": {"rotation": [wrist, roll, 0]}}


def swing(windup, hit, follow):
    """振りかぶる(0.3) → タメる(0.36) → 一気に振る(0.45 = 命中, 0.5) → 振り抜きで止める(0.66) → 戻す"""
    rest = {**fist(), "hand": {"rotation": [0, 0, 0]}}
    return [(0, rest), (0.3, windup), (0.36, windup), (0.45, hit), (0.5, follow), (0.66, follow), (0.8, rest)]


slash = swing(cut(-55, 4, r=(85, 15, 25), roll=45), cut(15, -10, r=(85, 5, 0), roll=45), cut(60, -10, r=(85, 5, -20), roll=45))
slash_back = swing(cut(55, 4, r=(85, 15, -25), roll=45), cut(-15, -10, r=(85, 5, 0), roll=45), cut(-60, -10, r=(85, 5, 20), roll=45))
stab = swing(cut(-10, 8, r=(170, 35, 0)), cut(10, -18, r=(80, 5, 0)), cut(14, -24, r=(45, 5, 0)))

# 攻撃の踏み込み: 脚と腰だけ。立ち止まって攻撃した時に上半身の曲へ重ねる（移動中は歩きの脚のまま）
def step(drop=0, sway=0, r=(0, 0), l=(0, 0)):
    """r / l は足首のずれ (上, 後ろ)。前へ踏み出す足は後ろが負"""
    pose = frame(drop=drop, sway=sway, feet=(r, l))
    return {bone: pose[bone] for bone in (ROOT, *LEGS["R"], *LEGS["L"])}


def lunge(front, far, back, drop, sway=0):
    """front の足を far px 踏み出し、反対の足を back px 引いて腰を落とす。0.25 秒は踏み出し足が浮く"""
    def feet(f, b):
        return {"r": f, "l": b} if front == "R" else {"r": b, "l": f}

    return [(0, step()), (0.25, step(drop * 0.4, -sway, **feet((7, -far * 0.4), (0, back * 0.5)))),
            (0.45, step(drop, sway, **feet((0, -far), (0, back)))),
            (0.6, step(drop, sway, **feet((0, -far), (0, back)))), (0.8, step())]


ATTACK_LEGS = {
    "punch_right": lunge("L", 14, 10, 11, 2), "punch_left": lunge("R", 14, 10, 11, -2),
    "slash": lunge("L", 18, 12, 16, 4), "slash_back": lunge("R", 18, 12, 16, -4),
    "stab": lunge("R", 26, 16, 20),
}

# 搭乗: 身を屈めて右手を差し出す → 握り込んで胸へ引き上げる → ハッチを一度大きく開いて迎え、落ち着く
# （手の位置は GrauwolfEntity の HAND_REACH / HAND_LIFT と対応。値はしゃがみ姿勢からの置き換え）
def board_track(keys, make):
    return [(t, make(v)) for t, v in keys]


BOARD = {
    "Rarm": [(0, (0, 0)), (0.15, (-14, 8)), (0.5, (50, 35)), (0.7, (50, 35)), (1.3, (75, 30)), (1.5, (75, 30)),
             (1.8, (0, 0))],
    "Lower arm": [(0, 0), (0.15, 30), (0.5, 0), (0.7, 6), (1.3, 0), (1.5, 0), (1.8, 0)],
    "Larm": [(0, 0), (0.5, -18), (1.3, -10), (1.8, 0)],
    "Lower_arm2": [(0, 0), (0.5, 34), (1.3, 18), (1.8, 0)],
    "Body": [(0, -10), (0.15, -7), (0.55, -18), (0.75, -17), (1.3, -6), (1.55, -12), (1.8, -10)],
    "hatch": [(0, OPEN), (0.6, OPEN), (1.0, OPEN + 14), (1.5, OPEN + 12), (1.8, OPEN)],
    "Bottomhatch": [(0, LOW), (0.6, LOW), (1.0, LOW - 9), (1.5, LOW - 7), (1.8, LOW)],
}
board = [(t, {name: {"rotation": [v[0], v[1], 0] if isinstance(v, tuple) else [v, 0, 0]}})
         for name, keys in BOARD.items() for t, v in keys]

merged = {}
for t, pose in board:
    merged.setdefault(t, {}).update(pose)
board = sorted(merged.items())

# 召喚の登場: 脚を開いて降下 → 深く沈んで着地し踏ん張る → 立て直してから、いつもの片膝でハッチを開ける
def deploy_frame(t):
    def at(*keys):
        return track(t, list(keys))

    k = at((0, 0), (0.12, 1), (0.9, 1), (1.6, 0))  # 片膝の度合い
    lean = at((0, -6), (0.12, -58), (0.3, -55), (0.9, -53), (1.45, -26), (1.7, -22), (2.0, 0))
    roll = at((0, 0), (0.12, -12), (0.9, -12), (1.45, 0))  # 右肩を落として拳を地面まで届かせる
    right = at((0, 171), (0.12, 63), (0.3, 60), (0.9, 58), (1.45, 34), (1.7, 28), (2.0, 0))  # 振り上げた右拳を打ち下ろす
    left = at((0, -30), (0.12, 14), (0.9, 18), (1.45, 34), (1.7, 28), (2.0, 0))  # 起き上がりは腕を重く垂らす
    pose = frame(drop=at((0, 8), (0.12, CROUCH), (0.9, CROUCH), (1.45, 9), (1.7, 7), (2.0, 0)), lean=lean, k=k,
                 roll=roll, feet=((0, 0), (0, FRONT_FOOT * k)), arm=(right, left), hatch=0)
    pose["Lower arm"] = rx(at((0, 45), (0.12, -28), (0.9, -25), (1.45, 25), (2.0, 0)))
    pose["Lower_arm2"] = rx(at((0, 0), (0.12, 40), (0.9, 35), (1.45, 25), (2.0, 0)))
    return pose


def fall_frame(lean, sway):  # 降下中: 右拳を頭上に振りかぶる
    pose = frame(drop=8, lean=lean, arm=(171 + sway - lean, -30 + sway - lean), feet=((20, -6), (13, 10)))
    pose["Lower arm"] = rx(45)
    return pose


# 着地: 右膝と右拳を叩き付けて静止 → 胸を張って一気に起き上がる
deploy_fall = [(t, fall_frame(lean, sway)) for t, lean, sway in ((0, -6, 0), (0.3, -8, -5), (0.6, -6, 0))]
deploy_land = [(i / 20, deploy_frame(i / 20)) for i in range(41)]
deploy_land += [(round(t + 2.0, 3), pose) for t, pose in crouch if t > 0]
KEEP = bb.get("animations", [])
# 泳ぎ: 前傾して腕を交互にかき、脚はばた足。操縦席の視点がずれないよう胴は寝かせ切らない
def swim_frame(p, lean, reach, stroke, elbow, kick, lift):
    w = 2 * math.pi * p
    s = math.sin(w)
    pose = frame(lean=lean + 1.5 * math.cos(2 * w), roll=3 * s if stroke > 30 else 0,
                 feet=((lift + kick * s, 6 + kick * s), (lift - kick * s, 6 - kick * s)), toe=(25, 25),
                 arm=(reach + stroke * math.cos(w) - lean, reach - stroke * math.cos(w) - lean))
    pose["Lower arm"] = rx(elbow + elbow * 0.7 * s)
    pose["Lower_arm2"] = rx(elbow - elbow * 0.7 * s)
    return pose
swim = [(i / 20 * 1.6, swim_frame(i % 20 / 20, -22, 60, 70, 30, 7, 14)) for i in range(21)]
swim_idle = [(i / 20 * 3.0, swim_frame(i % 20 / 20, -6, 35, 10, 25, 4, 9)) for i in range(21)]
# 大破: 被弾でのけぞる → よろける → 右膝から崩れ落ち、前のめりに傾いて力尽きる
def destroyed_frame(t):
    def at(*keys):
        return track(t, list(keys))

    a = at((0, 0), (0.45, 0.12), (0.7, 0.1), (1.2, 1))  # 片膝の度合い
    hop = 7 * math.sin(math.pi * a)
    lean = at((0, 0), (0.1, 10), (0.45, -6), (0.7, 4), (1.2, -16), (1.5, -48), (1.8, -40), (2.2, -43))
    arms = (at((0, 0), (0.1, -30), (0.5, 25), (1.2, 4), (1.6, 18), (2.2, 12)),   # 腕は胴の傾きに付けず垂らす
            at((0, 0), (0.1, -45), (0.5, -10), (1.2, 30), (1.6, 6), (2.2, 10)))
    pose = frame(drop=CROUCH * a + at((0, 0), (0.1, -0.5), (0.3, 3), (0.7, 1), (1.2, 0), (1.35, 2), (1.6, 0)),
                 lean=lean, k=a, feet=((hop, 0), (hop, FRONT_FOOT * a)), arm=tuple(v - lean for v in arms),
                 roll=at((0, 0), (0.45, 9), (0.7, -4), (1.2, -10), (1.6, -19), (2.2, -17)),
                 hatch=at((1.3, 0), (1.5, 30), (1.8, 14), (2.2, 18)),
                 bottom=at((1.4, 0), (1.7, -25), (2.2, -20)))
    pose["Lower arm"] = rx(at((0, 0), (0.1, 30), (0.6, 10), (2.2, 5)))
    pose["Lower_arm2"] = rx(at((0, 0), (0.1, 50), (0.6, 5), (1.6, 20), (2.2, 15)))
    return pose


destroyed = [(i / 10, destroyed_frame(i / 10)) for i in range(23)]
bb["animations"] = [animation("deploy_fall", "loop", 0.6, deploy_fall), animation("deploy_land", "hold", 5.0, deploy_land),
                    animation("crouch", "hold", 3.0, crouch), animation("idle_empty", "loop", 6.0, empty),
                    animation("stand_up", "hold", 3.0, stand), animation("walk", "loop", 1.5, walk),
                    animation("dash", "loop", 1.0, dash),
                    animation("strafe_right", "loop", 1.0, strafe(1)),
                    animation("strafe_left", "loop", 1.0, strafe(-1)), animation("jump", "hold", 1.2, jump),
                    animation("dash_jump", "hold", 1.2, leap()),
                    animation("land", "once", 1.0, land),
                    animation("sneak", "hold", 0.5, sneak), animation("sneak_walk", "loop", 1.6, sneak_walk),
                    animation("punch_right", "once", 0.8, punch_right),
                    animation("punch_left", "once", 0.8, punch_left),
                    animation("slash", "once", 0.8, slash),
                    animation("slash_back", "once", 0.8, slash_back),
                    animation("stab", "once", 0.8, stab),
                    *[animation(n + "_legs", "once", 0.8, f) for n, f in ATTACK_LEGS.items()],
                    animation("board", "once", 1.8, board),
                    animation("destroyed", "hold", 2.2, destroyed),
                    animation("swim", "loop", 1.6, swim), animation("swim_idle", "loop", 3.0, swim_idle)]
if ONLY:
    bb["animations"] = [a for a in KEEP if a["name"] != ONLY] + [a for a in bb["animations"] if a["name"] == ONLY]
P.BB.write_text(json.dumps(bb, separators=(",", ":"), ensure_ascii=False), encoding="utf-8")
print("ok", [a["name"] for a in bb["animations"]])
