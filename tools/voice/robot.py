# 機械音声化: コムフィルタ（金属的な響き）+ リングモジュレーション + 粗いサンプリング
import sys
import numpy as np
import soundfile as sf

def robot(x, sr, k):  # k: 効きの強さ 0〜1
    y = x.copy()
    d = int(sr * 0.006)
    for i in range(d, len(y)):
        y[i] += 0.6 * k * y[i - d]
    t = np.arange(len(y)) / sr
    y = y * (1 - 0.5 * k + 0.5 * k * np.sin(2 * np.pi * 55 * t))
    hold = np.repeat(y[::3], 3)[:len(y)]  # 16kHz 相当
    y = (1 - 0.5 * k) * y + 0.5 * k * hold
    return y * (np.abs(x).max() / np.abs(y).max())

if __name__ == "__main__":
    x, sr = sf.read(sys.argv[1])
    for name, k in (("mild", 0.5), ("strong", 1.0)):
        out = robot(x, sr, k)
        assert len(out) == len(x) and np.isfinite(out).all()
        sf.write(sys.argv[1].replace(".wav", f"_robot_{name}.wav"), out, sr)
