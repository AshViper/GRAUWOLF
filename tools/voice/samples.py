# 声の候補を作る。実行: G:\JARVIS\vendor\Irodori-TTS\.venv の python で
import subprocess, sys
from pathlib import Path
sys.path.insert(0, r"G:\JARVIS")
from irodori_server import synthesize

OUT = Path(__file__).parent / "samples"
OUT.mkdir(exist_ok=True)
TEXT = "パイロット、認証。メインシステム、起動。戦闘モードに移行する。"
VOICES = {
    "A_heavy": ("低く太い声の男性。軍用機の人工知能のように、感情を抑えて淡々とゆっくり話す。", 11),
    "B_calm": ("落ち着いた低音の男性。冷静で知的なAIアシスタントの話し方。", 23),
    "C_rough": ("渋く低い中年男性。無骨で頼れる相棒の軍人のように、短く力強く話す。", 37),
}
# 無線・機内スピーカー風の軽い加工
FX = "highpass=f=110,lowpass=f=7000,aecho=0.8:0.6:12|24:0.25|0.15,volume=1.3"
for name, (caption, seed) in VOICES.items():
    raw = OUT / f"{name}_raw.wav"
    raw.write_bytes(synthesize(TEXT, caption, seed=seed, num_steps=24))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(raw), "-af", FX, "-ar", "48000", str(OUT / f"{name}.wav")], check=True)
    raw.unlink()
    print(name, flush=True)
