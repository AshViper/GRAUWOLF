# 機体の声を作る。実行: G:\JARVIS\vendor\Irodori-TTS\.venv の python で build.py（ffmpeg も必要）
import subprocess, sys
from pathlib import Path
import numpy as np
import soundfile as sf
sys.path.insert(0, r"G:\JARVIS")
from irodori_server import synthesize
from robot import robot

OUT = Path(__file__).resolve().parents[2] / "src/main/resources/assets/grauwolf/sounds/voice"
CAPTION = "低く太い声の男性。軍用機の人工知能のように、感情を抑えて淡々とゆっくり話す。"
SEED, SPEED, SEMITONES, ROBOT = 11, 1.35, -2, 0.3
LINES = {
    "pilot": "パイロット認証。メインシステム起動。",
    "ready": "戦闘モードに移行する。",
    "dismount": "降車を確認。待機する。",
    "drop": "投下開始。着地地点から離れろ。",
    "hatch": "着地完了。乗れ、パイロット。",
    "damage": "被弾した。",
    "warning": "警告。装甲、危険域。",
    "critical": "機体が限界だ。脱出しろ。",
}

OUT.mkdir(parents=True, exist_ok=True)
ratio = 2 ** (SEMITONES / 12)
for name, text in LINES.items():
    wav = synthesize(text, CAPTION, seed=SEED, num_steps=24)
    tmp = OUT / f"{name}.wav"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", "pipe:0", "-af",
        f"asetrate={round(48000 * ratio)},aresample=48000,atempo={SPEED / ratio},highpass=f=110,lowpass=f=7000,aecho=0.8:0.6:12|24:0.25|0.15",
        "-ac", "1", str(tmp)], input=wav, check=True)
    x, sr = sf.read(tmp)
    tmp.unlink()
    loud = np.flatnonzero(np.abs(x) > 0.02 * np.abs(x).max())
    x = x[max(0, loud[0] - sr // 50):loud[-1] + sr // 5]  # 前後の無音を削る
    x = robot(x, sr, ROBOT)
    sf.write(OUT / f"{name}.ogg", x * (0.9 / np.abs(x).max()), sr, format="OGG", subtype="VORBIS")
    print(name, f"{len(x) / sr:.1f}s", flush=True)
