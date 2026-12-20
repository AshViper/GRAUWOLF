"""art/ の bbmodel（正本は作者の PC 版）から geo.json とテクスチャを書き出す。 python tools/bb2geo.py"""
from PIL import Image
import random
import io
import base64, json, math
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


def turn(r, v):
    """Blockbench の回転（X→Y→Z の順に適用）。"""
    x, y, z = v
    a, b, c = (math.radians(k) for k in r)
    y, z = y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)
    x, z = x * math.cos(b) + z * math.sin(b), -x * math.sin(b) + z * math.cos(b)
    x, y = x * math.cos(c) - y * math.sin(c), x * math.sin(c) + y * math.cos(c)
    return [x, y, z]


def placed(e):
    """回転後の中心と、操縦者側の面の中心（ローカル X が厚み）。"""
    r, o = e.get("rotation", [0, 0, 0]), e.get("origin", [0, 0, 0])
    mid = turn(r, [(e["from"][i] + e["to"][i]) / 2 - o[i] for i in range(3)])
    mid = [mid[i] + o[i] for i in range(3)]
    normal = turn(r, [1, 0, 0])
    if normal[2] < 0:
        normal = [-k for k in normal]
    half = (e["to"][0] - e["from"][0]) / 2
    return mid, [mid[i] + normal[i] * half for i in range(3)]


def java(rows):
    return ",\n".join("            {" + ", ".join(f"{k:.4f}F" for k in row) + "}" for row in rows)


def cockpit(group, mine):
    """コックピットの画面・ボタン・レバーの位置を Java に書き出す。レバーは倒せるよう1本ずつボーンにする。"""
    displays, buttons = {}, []
    for e in mine:
        if e["name"] == "display":
            mid, face = placed(e)
            size = [e["to"][i] - e["from"][i] for i in range(3)]
            up = turn(e["rotation"], [0, 1, 0])
            # 0 正面上の横長、1 左、2 右、3 中央、4 下
            key = 0 if size[2] > 5 else 4 if mid[1] < 95 else 1 if mid[0] < -2 else 2 if mid[0] > 2 else 3
            displays[key] = [*face, size[2], size[1], up[1], up[2]]
            bones.append({"name": f"display{key}", "parent": group, "pivot": pivot(mid), "cubes": [cube(e)]})
    for e in mine:
        if e["name"] == "button":
            mid, face = placed(e)
            # ボタンが切り替える画面。中央下の右列は正面上の画面
            owner = 4 if mid[1] < 95 else 1 if mid[0] < -5 else 2 if mid[0] > 5 else 3 if mid[0] < 0 else 0
            column = 0 if owner != 4 else 0 if mid[0] < -1.5 else 2 if mid[0] > 1.5 else 1
            buttons.append((owner, column, -round(mid[1], 1), round(mid[2], 1), mid[0], face))
    rows, last, index = [], None, 0
    for owner, column, *_, face in sorted(buttons):
        index = index + 1 if (owner, column) == last else 0
        last = (owner, column)
        rows.append([*face, owner, index])
    levers = sorted((e for e in mine if e["name"] == "Lever"), key=lambda e: placed(e)[0][0])
    assert len(displays) == 5 and len(levers) == 4 and rows, "コックピットの構成が想定と違う"
    for i, e in enumerate(levers):
        bones.append({"name": f"ctl_lever{i}", "parent": group, "pivot": pivot(placed(e)[0]), "cubes": [cube(e)]})
    (ROOT / "src/main/java/com/grauwolf/client/CockpitLayout.java").write_text(f"""package com.grauwolf.client;

// tools/bb2geo.py が生成する。座標はモデル px（Blockbench の向き）
final class CockpitLayout {{
    /** 面の中心 x,y,z, 幅, 高さ, 上向きの y,z */
    static final float[][] DISPLAYS = {{
{java([displays[k] for k in range(5)])}
    }};
    /** 面の中心 x,y,z, 切り替える画面, 列内の番号 */
    static final float[][] BUTTONS = {{
{java(rows)}
    }};
    /** 中心 x,y,z（左外、左内、右内、右外の順） */
    static final float[][] LEVERS = {{
{java([placed(e)[0] for e in levers])}
    }};
}}
""", encoding="utf-8", newline="\n")


def walk(node, parent):
    g = {**groups.get(node["uuid"], {}), **node}
    bone = {"name": g["name"], "pivot": pivot(g.get("origin", [0, 0, 0]))}
    if parent:
        bone["parent"] = parent
    if any(g.get("rotation", [0, 0, 0])):
        bone["rotation"] = rot(g["rotation"])
    mine = [elements[c] for c in g["children"] if isinstance(c, str)]
    cubes = [cube(e) for e in mine if e["name"] not in ("monitor", "display", "Lever")]
    if cubes:
        bone["cubes"] = cubes
    bones.append(bone)
    screens = [cube(e) for e in mine if e["name"] == "monitor"]
    if screens:  # 一人称で消して窓にできるよう別ボーンにする
        bones.append({"name": g["name"] + "_monitor", "parent": g["name"], "pivot": bone["pivot"], "cubes": screens})
    if g["name"] == "cockpit":
        cockpit(g["name"], mine)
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
# 発光マスク: テクスチャの鮮やかな画素（ランプ類のシアン・赤・黄）だけを残す
tex = Image.open(io.BytesIO(png)).convert("RGBA")
mask = Image.new("RGBA", tex.size)
mask.putdata([p if p[3] and max(p[:3]) > 153 and max(p[:3]) - min(p[:3]) > 0.4 * max(p[:3]) else (0, 0, 0, 0)
              for p in tex.get_flattened_data()])
if not mask.getbbox():  # 空だと GeckoLib の発光レイヤーが起動時に落ちる。テクスチャの透明な1画素を指しておく
    mask.putpixel(next((x, y) for y in range(tex.height) for x in range(tex.width) if not tex.getpixel((x, y))[3]), (0, 0, 0, 1))
mask.save(ASSETS / "textures/entity" / f"{ID}_glowmask.png")
# 染色版（k7_grauwolf_<色>.png は手描き）にも同じ発光マスクを配る。magenta は未作成
for color in "white orange light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split():
    mask.save(ASSETS / "textures/entity" / f"{ID}_{color}_glowmask.png")


# 大破した機体: 元のテクスチャを焼け焦げさせ、焦げの縁に残り火（発光）を散らす
def noise(cell, seed):
    """cell px 角のなめらかなむら（0..255）"""
    size = (tex.width // cell + 1, tex.height // cell + 1)
    small = Image.frombytes("L", size, random.Random(seed).randbytes(size[0] * size[1]))
    return small.resize((size[0] * cell, size[1] * cell), Image.BICUBIC).crop((0, 0, *tex.size)).get_flattened_data()


rng = random.Random(3)
burnt, embers = [], []
for (r, g, b, a), soot, rust, spot in zip(tex.get_flattened_data(), noise(24, 1), noise(12, 2), noise(6, 4)):
    lum = (r * 3 + g * 6 + b) / 10
    color, glow = (lum * 0.55 + 14, lum * 0.52 + 13, lum * 0.5 + 13), (0, 0, 0, 0)
    if soot > 150:      # 煤
        color = tuple(v * 0.45 for v in color)
    elif rust > 165:    # 焼けて塗装が剥げた鉄
        color = (lum * 0.8 + 28, lum * 0.48 + 16, lum * 0.3 + 10)
    if a and 147 <= soot <= 153 and spot > 150 and rng.random() < 0.35:
        color = (255, rng.randint(80, 170), 20)
        glow = (*color, 255)
    burnt.append((*(int(v + rng.randint(-4, 4)) if not glow[3] else v for v in color), a) if a else (0, 0, 0, 0))
    embers.append(glow)
burnt = [tuple(max(0, min(255, v)) for v in p) for p in burnt]
for name, data in (("_wreck", burnt), ("_wreck_glowmask", embers)):
    image = Image.new("RGBA", tex.size)
    image.putdata(data)
    assert image.getbbox(), name + " が空"
    image.save(ASSETS / "textures/entity" / f"{ID}{name}.png")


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
# 降車の unboard は board の時間反転
board = anims["board"]
anims["unboard"] = dict(board, bones={b: {c: {f'{board["animation_length"] - float(t):.3f}': v for t, v in reversed(list(k.items()))}
                                          for c, k in ch.items()} for b, ch in board["bones"].items()})
(ASSETS / "animations/entity").mkdir(parents=True, exist_ok=True)
(ASSETS / "animations/entity" / f"{ID}.animation.json").write_text(
    json.dumps({"format_version": "1.8.0", "animations": anims}, separators=(",", ":")), encoding="utf-8")
print(f"bones={len(bones)} cubes={len(elements)} png={len(png)} anims={list(anims)}")
