"""bbmodel をアニメの指定時刻で描く簡易プレビュー。 python tools/preview.py out.png [anim:time ...]"""
import base64, io, json, math, sys
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
BB = ROOT / "art/K-7 GRAUWOLF.bbmodel"


def load():
    return json.loads(BB.read_text(encoding="utf-8"))


def tree(bb):
    """名前 -> グループ（parent と cube の uuid 付き）"""
    groups = {g["uuid"]: g for g in bb.get("groups", [])}
    out = {}

    def walk(node, parent):
        g = {**groups.get(node["uuid"], {}), **node}
        out[g["name"]] = {"uuid": g["uuid"], "parent": parent, "origin": g.get("origin", [0, 0, 0]),
                          "rotation": g.get("rotation", [0, 0, 0]),
                          "cubes": [c for c in g["children"] if isinstance(c, str)]}
        for c in g["children"]:
            if not isinstance(c, str):
                walk(c, g["name"])

    for top in bb["outliner"]:
        walk(top, None)
    return out


def rotate(p, o, r):
    x, y, z = (p[i] - o[i] for i in range(3))
    a, b, c = (math.radians(v) for v in r)
    y, z = y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)
    x, z = x * math.cos(b) + z * math.sin(b), -x * math.sin(b) + z * math.cos(b)
    x, y = x * math.cos(c) - y * math.sin(c), x * math.sin(c) + y * math.cos(c)
    return [x + o[0], y + o[1], z + o[2]]


def to_world(p, name, bones, pose):
    """pose: 名前 -> {rotation:[..], position:[..]}（bbmodel 座標系の差分）"""
    while name:
        g, d = bones[name], pose.get(name, {})
        p = rotate(p, g["origin"], [g["rotation"][i] + d.get("rotation", [0, 0, 0])[i] for i in range(3)])
        p = [p[i] + d.get("position", [0, 0, 0])[i] for i in range(3)]
        name = g["parent"]
    return p


def sample(bb, bones, anim, t):
    a = next(x for x in bb["animations"] if x["name"] == anim)
    ids = {g["uuid"]: n for n, g in bones.items()}
    pose = {}
    for uid, animator in a["animators"].items():
        for channel in ("rotation", "position"):
            keys = sorted((k for k in animator["keyframes"] if k["channel"] == channel), key=lambda k: k["time"])
            if not keys:
                continue
            lo = max((k for k in keys if k["time"] <= t), key=lambda k: k["time"], default=keys[0])
            hi = min((k for k in keys if k["time"] >= t), key=lambda k: k["time"], default=keys[-1])
            f = 0 if hi["time"] == lo["time"] else (t - lo["time"]) / (hi["time"] - lo["time"])
            v = [float(lo["data_points"][0][c]) * (1 - f) + float(hi["data_points"][0][c]) * f for c in "xyz"]
            # キーフレームは x(,y) が bbmodel の座標と逆符号
            v = [-v[0], -v[1], v[2]] if channel == "rotation" else [-v[0], v[1], v[2]]
            pose.setdefault(ids[uid], {})[channel] = v
    return pose


FACES = {"north": (0, 1, 3, 2), "south": (4, 6, 7, 5), "west": (0, 2, 6, 4), "east": (1, 5, 7, 3),
         "down": (0, 4, 5, 1), "up": (2, 3, 7, 6)}


def render(bb, pose, yaw, size=480, scale=2.6, only=None):
    bones = tree(bb)
    tex = Image.open(io.BytesIO(base64.b64decode(bb["textures"][0]["source"].split(",", 1)[1]))).convert("RGB")
    el = {e["uuid"]: e for e in bb["elements"]}
    quads = []
    for name, g in bones.items():
        if only and name not in only:
            continue
        for uid in g["cubes"]:
            e = el[uid]
            f, t = e["from"], e["to"]
            pts = []
            for i in range(8):
                p = [t[0] if i & 1 else f[0], t[1] if i & 2 else f[1], t[2] if i & 4 else f[2]]
                p = rotate(p, e.get("origin", [0, 0, 0]), e.get("rotation", [0, 0, 0]))
                pts.append(rotate(to_world(p, name, bones, pose), [0, 0, 0], [0, yaw, 0]))
            for face, idx in FACES.items():
                u = e["faces"][face]["uv"]
                box = (int(min(u[0], u[2])), int(min(u[1], u[3])), int(max(u[0], u[2])) + 1, int(max(u[1], u[3])) + 1)
                col = tex.crop(box).resize((1, 1), Image.BOX).getpixel((0, 0))
                q = [pts[i] for i in idx]
                a, b = [q[1][i] - q[0][i] for i in range(3)], [q[3][i] - q[0][i] for i in range(3)]
                n = [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
                light = 0.8 + 0.7 * abs(n[1]) / (math.hypot(*n) or 1)
                quads.append((sum(p[2] for p in q) / 4, q, tuple(min(255, int(c * light)) for c in col)))
    img = Image.new("RGB", (size, size), (150, 180, 220))
    d = ImageDraw.Draw(img)
    ground = size - 30
    d.line([(0, ground), (size, ground)], fill=(60, 90, 50), width=2)
    for _, q, col in sorted(quads, key=lambda q: -q[0]):  # カメラは -Z 側
        d.polygon([(size / 2 - p[0] * scale, ground - p[1] * scale) for p in q], fill=col)
    return img


if __name__ == "__main__":
    bb = load()
    shots = []
    for spec in sys.argv[2:] or ["rest"]:
        pose = {}
        if spec != "rest":
            anim, t = spec.split(":")
            pose = sample(bb, tree(bb), anim, float(t))
        shots.append((spec, [render(bb, pose, yaw) for yaw in (90, 35)]))
    sheet = Image.new("RGB", (480 * len(shots), 960))
    for i, (spec, views) in enumerate(shots):
        for j, v in enumerate(views):
            sheet.paste(v, (480 * i, 480 * j))
        ImageDraw.Draw(sheet).text((480 * i + 6, 6), spec, fill=(0, 0, 0))
    sheet.save(sys.argv[1])
