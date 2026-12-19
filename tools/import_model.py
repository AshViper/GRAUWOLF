"""作者のモデルを art/ に取り込み直す。アニメは art/ 側を引き継ぐ。
python tools/import_model.py ["F:/BlockBench/bbmodel/K-7 GRAUWOLF.bbmodel"]  → 続けて bb2geo.py"""
import json, sys
import preview as P

src = sys.argv[1] if len(sys.argv) > 1 else "F:/BlockBench/bbmodel/K-7 GRAUWOLF.bbmodel"
new = json.loads(open(src, encoding="utf-8").read())
old = P.load()

# ハッチは閉じた形が静止姿勢。開けたまま保存されていても閉じて取り込む（開閉はアニメが行う）
for g in new.get("groups", []):
    if g.get("name") == "hatch" and any(g.get("rotation", [0, 0, 0])):
        print("hatch の回転", g["rotation"], "を 0 に戻しました")
        g["rotation"] = [0, 0, 0]

anims = new.get("animations") or old.get("animations", [])
ids = {g["uuid"] for g in P.tree(new).values()}
missing = {a["name"] for x in anims for u, a in x["animators"].items() if u not in ids}
assert not missing, f"アニメが参照するボーンが新しいモデルに無い: {missing}"
new["animations"] = anims
P.BB.write_text(json.dumps(new, separators=(",", ":"), ensure_ascii=False), encoding="utf-8")
print("取り込み完了 cubes", len(new["elements"]), "anims", len(anims))
