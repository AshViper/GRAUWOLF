"""機体の SE を CC0 の実録（FSD50K）から作る。python build.py → project.json（sfx.py render で書き出す）"""
import sys

sys.path.insert(0, r'C:/Users/nagis/.claude/plugins/cache/sfx-skill/sfx-skill/0.4.0/skills/sound-effects/scripts')
from sfxkit import *

D, E = 'fsd50k-dev', 'fsd50k-eval'


def r(file, start, length, cents=0, gain=0.0, offset=0.0, filt=None, pack=D, **kw):
    return rec(pack, file if isinstance(file, list) else str(file), start, length, offset=offset, cents=cents, gain=gain, filt=filt, **kw)


# 合成は使わない。低音・地鳴り・割れ・風切り・噴射もすべて実録を使う
def low(start, length, gain=0.0, hz=250, **kw):       # こもった爆発の胴鳴り
    return r(149966, start, length, gain=gain, filt=lp(hz), **kw)


def quake(start, length, gain=0.0, hz=300, **kw):     # 雷の地鳴り
    return r(397952, start, length, offset=0.75, gain=gain, filt=lp(hz), pack=E, **kw)


def snap(start, gain=0.0):
    return r(348937, start, 0.3, offset=0.29, gain=gain)


ONSET = {332661: 0.023, 346692: 0.481}  # 打撃の頭（秒）


def hit(file, length, cents, gain=0.0):
    return r(file, 0, length, offset=ONSET[file], cents=cents, gain=gain,
             env=[[0, 0, 'cos'], [0.003, 1], [length * 0.35, 1, 'cos'], [length, 0]])


def s(sid, layers, **kw):
    return sound(sid, 'impact', '', layers, **kw)


sounds = [
    # 重い一歩「どしん」: 鈍い衝撃(332661)と体が倒れる音(346692)を下げて重ねる。響きが耳につくので短く切る
    s('step', [r(f, 0, 0.4, offset={332661: 0.023, 346692: 0.481}[f], cents=-600, env=[[0, 0, 'cos'], [0.003, 1], [0.15, 1, 'cos'], [0.4, 0]])
               for f in (332661, 346692)], variants=3),
    # 降下の着地: 足音と同じ 2 素材をもっと下げ、こもった低音と短い大扉の衝撃を足す
    s('land', [hit(332661, 0.9, -900), hit(346692, 0.9, -900), low(0, 0.7),
               r(406197, 0, 1.2, cents=-800, gain=-4)]),
    # ジャンプ: 油圧が抜けて蹴り出す / 着地: 足音を重く長くした形
    s('jump', [r(234782, 0, 0.5, cents=-400), hit(332661, 0.3, -500, gain=-5)]),
    s('jump_land', [hit(332661, 0.6, -900), hit(346692, 0.6, -900), low(0, 0.45, gain=-2, hz=180),
                    r(48980, 0, 0.4, cents=-700, gain=-10)], variants=2),
    # 被弾: 装甲を叩く金属音 / 大破
    s('hurt', [r(319529, 0, 0.45, cents=-700), r(164220, 0, 0.45, cents=-500, gain=-4)], variants=3),
    s('destroy', [r(406197, 0, 2.0, cents=-800), low(0, 1.2), r(48980, 0.15, 1.4, cents=-900, gain=-4),
                  hit(346692, 0.9, -1000)]),
    s('land_metal', [r(48980, 0, 1.2, cents=-700), r(164562, 0.02, 1.4, cents=-800, gain=-8),
                     low(0, 0.4, gain=-6)]),
    # 駆動: ラチェットの噛み合いを低くして、油圧の抜ける息を重ねる
    s('servo', [r(386202, 0, 0.8, cents=-700, offset=0.3), r(234782, 0, 0.8, cents=-500, gain=-9)]),
    s('grab', [r(345066, 0, 0.8, cents=-500, pack=E), r(386218, 0.03, 0.7, cents=-600, gain=-5),
               low(0, 0.2, gain=-8)]),
    s('hatch_open', [r(234782, 0, 1.2, cents=-200, gain=-4), r(386203, 0.1, 1.1, cents=-500),
                     r(369924, 0.05, 1.4, cents=-500, gain=-10)]),
    s('hatch_close', [r(48980, 0.18, 1.1, cents=-400), r(345066, 0.16, 0.9, cents=-600, gain=-3, pack=E),
                      r(234782, 0, 0.5, cents=200, gain=-12), low(0.18, 0.35, gain=-6)]),
    # 起動: リレーの投入 → モーターが回り上がる
    s('boot', [r(345066, 0, 0.5, cents=-200, gain=-4, pack=E), r(398675, 0.15, 2.6, cents=-400, gain=-3,
                                                       env=[[0, 0, 'cos'], [0.9, 1], [2.0, 1, 'cos'], [2.6, 0]]),
               r(386271, 0.3, 0.75, cents=-900, gain=-9), r(386204, 1.7, 0.7, cents=-300, gain=-8)]),
    # 降下の噴射: 爆発の胴鳴りを持続させ、噴流のノイズを重ねる
    s('thruster', [r(264031, 0, 2.2, cents=-200, offset=0.3, gain=-3,
                     env=[[0, 0, 'cos'], [0.3, 1], [1.6, 1, 'cos'], [2.2, 0]]),
                   r(244926, 0, 2.2, cents=-700, gain=-6),
                   r(219466, 0, 2.2, offset=10.5, gain=-4, filt=lp(1500),
                     env=[[0, 0, 'cos'], [0.25, 1], [1.7, 1, 'cos'], [2.2, 0]])]),
    s('punch_swing', [r(398608, 0, 0.55, offset=1.42, cents=-900, pack=E), r(386204, 0, 0.5, cents=-800, gain=-9),
                      r(234782, 0, 0.45, cents=-700, gain=-10)]),
    s('punch_hit', [r(164561, 0, 0.9, cents=-900), r(332661, 0, 0.45, cents=-300), r(48980, 0, 0.8, cents=-200, gain=-6),
                    low(0, 0.35, gain=-2), snap(0, gain=-6)], variants=3),
]
save('project.json', 'GRAUWOLF SE', sounds, variants=1)
