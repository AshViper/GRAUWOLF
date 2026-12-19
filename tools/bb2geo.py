"""art/ の bbmodel（正本は作者の PC 版）から geo.json とテクスチャを書き出す。 python tools/bb2geo.py"""
import base64, json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/grauwolf"
ID = "k7_grauwolf"

bb = json.loads((ROOT / "art/K-7 GRAUWOLF.bbmodel").read_text(encoding="utf-8"))
groups = {g["uuid"]: g for g in bb.get("groups", [])}  # 5.0 形式はグループ本体がここにある
elements = {e["uuid"]: e for e in bb["elements"]}


def n(v):
    v = round(v, 5) + 0.0
    return int(v) if v == int(v) else v


def pivot(o):
    return [n(-o[0]), n(o[1]), n(o[2])]


def rot(r):
    return [n(-r[0]), n(-r[1]), n(r[2])]


def cube(e):
    f, t, inf = e["from"], e["to"], e.get("inflate", 0)
    out = {"origin": [n(-t[0]), n(f[1]), n(f[2])], "size": [n(t[i] - f[i]) for i in range(3)]}
    if any(e.get("rotation", [0, 0, 0])):
        out["pivot"], out["rotation"] = pivot(e.get("origin", [0, 0, 0])), rot(e["rotation"])
    if inf:
        out["inflate"] = inf
    out["uv"] = {}
    for name, face in e["faces"].items():
        if face.get("texture") is None:
            continue
        assert not face.get("rotation"), "UV 回転は未対応"
        u1, v1, u2, v2 = face["uv"]
        uv, size = [u1, v1], [u2 - u1, v2 - v1]
        if name in ("up", "down"):  # Blockbench の bedrock 書き出しと同じ反転
            uv, size = [u2, v2], [-size[0], -size[1]]
        out["uv"][name] = {"uv": [n(x) for x in uv], "uv_size": [n(x) for x in size]}
    return out


bones = []


def walk(node, parent):
    g = {**groups.get(node["uuid"], {}), **node}
    bone = {"name": g["name"], "pivot": pivot(g.get("origin", [0, 0, 0]))}
    if parent:
        bone["parent"] = parent
    if any(g.get("rotation", [0, 0, 0])):
        bone["rotation"] = rot(g["rotation"])
    mine = [elements[c] for c in g["children"] if isinstance(c, str)]
    cubes = [cube(e) for e in mine if e["name"] != "monitor"]
    if cubes:
        bone["cubes"] = cubes
    bones.append(bone)
    screens = [cube(e) for e in mine if e["name"] == "monitor"]
    if screens:  # 一人称で消して窓にできるよう別ボーンにする
        bones.append({"name": g["name"] + "_monitor", "parent": g["name"], "pivot": bone["pivot"], "cubes": screens})
    for c in g["children"]:
        if not isinstance(c, str):
            walk(c, g["name"])


for top in bb["outliner"]:
    walk(top, None)

assert len({b["name"] for b in bones}) == len(bones), "ボーン名が重複"
assert sum(len(b.get("cubes", [])) for b in bones) == len(elements), "キューブが欠けた"

geo = {"format_version": "1.12.0", "minecraft:geometry": [{
    "description": {"identifier": "geometry." + ID,
                    "texture_width": bb["resolution"]["width"], "texture_height": bb["resolution"]["height"],
                    "visible_bounds_width": 10, "visible_bounds_height": 10, "visible_bounds_offset": [0, 4, 0]},
    "bones": bones}]}
(ASSETS / "geo/entity").mkdir(parents=True, exist_ok=True)
(ASSETS / "geo/entity" / f"{ID}.geo.json").write_text(json.dumps(geo, separators=(",", ":")), encoding="utf-8")

png = base64.b64decode(bb["textures"][0]["source"].split(",", 1)[1])
(ASSETS / "textures/entity").mkdir(parents=True, exist_ok=True)
(ASSETS / "textures/entity" / f"{ID}.png").write_bytes(png)


# アニメ: キーフレームの値は Blockbench の書き出しと同じくそのまま渡す
def value(v):
    try:
        return n(float(v))
    except ValueError:
        return v  # molang 式


anims = {}
for a in bb.get("animations", []):
    out = {"loop": {"loop": True, "hold": "hold_on_last_frame"}.get(a["loop"], False),
           "animation_length": a["length"], "bones": {}}
    for animator in a["animators"].values():
        channels = out["bones"].setdefault(animator["name"], {})
        for k in sorted(animator["keyframes"], key=lambda k: k["time"]):
            v = [value(k["data_points"][0][c]) for c in "xyz"]
            if k["interpolation"] == "catmullrom":
                v = {"post": v, "lerp_mode": "catmullrom"}
            channels.setdefault(k["channel"], {})[f'{k["time"]:.3f}'] = v
    anims[a["name"]] = out
(ASSETS / "animations/entity").mkdir(parents=True, exist_ok=True)
(ASSETS / "animations/entity" / f"{ID}.animation.json").write_text(
    json.dumps({"format_version": "1.8.0", "animations": anims}, separators=(",", ":")), encoding="utf-8")
print(f"bones={len(bones)} cubes={len(elements)} png={len(png)} anims={list(anims)}")
