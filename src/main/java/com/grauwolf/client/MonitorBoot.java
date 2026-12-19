package com.grauwolf.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * モニターの面だけの起動演出: 待機画面 → 中央の光の線 → 上下に開いて外が映る → 走査線が消える。
 * monitor キューブの頂点を受け取り、面を細かく割って「そのパネルの画面上の位置」で塗る。
 * 深度はモニターのマスクが書いてあるので、手前に見える面だけに乗る。
 */
final class MonitorBoot implements VertexConsumer {
    private static final int FIRST_OPEN = 18; // 座ってからハッチが閉じ切るまで待つ
    private static final int STAGGER = 3;
    private static final int CELLS = 48;
    private static final int[][] CORNERS = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
    static final int END = FIRST_OPEN + STAGGER * 5 + 18;

    private final List<Vector3f> vertices = new ArrayList<>();

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        vertices.add(new Vector3f(x, y, z)); // カメラからの相対位置
        return this;
    }

    @Override
    public VertexConsumer setColor(int red, int green, int blue, int alpha) {
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        return this;
    }

    /** 1 枚のパネル。向きは視点からパネル中心を見た軸。 */
    private static final class Panel {
        final List<Vector3f[]> quads = new ArrayList<>();
        final Vector3f forward = new Vector3f();
        Vector3f right;
        Vector3f up;
        float minU = Float.MAX_VALUE, maxU = -Float.MAX_VALUE, minV = Float.MAX_VALUE, maxV = -Float.MAX_VALUE;
        float depth = Float.MAX_VALUE;

        boolean touches(Vector3f[] quad) {
            for (Vector3f[] other : quads) {
                for (Vector3f a : other) {
                    for (Vector3f b : quad) {
                        if (a.distanceSquared(b) < 1.0E-6F) return true;
                    }
                }
            }
            return false;
        }

        void measure() {
            int count = 0;
            for (Vector3f[] quad : quads) {
                for (Vector3f p : quad) {
                    forward.add(p);
                    count++;
                }
            }
            forward.div(count).normalize();
            right = new Vector3f(forward).cross(0, 1, 0).normalize();
            up = new Vector3f(right).cross(forward);
            for (Vector3f[] quad : quads) {
                for (Vector3f p : quad) {
                    float d = p.dot(forward);
                    if (d < 0.05F) continue;
                    minU = Math.min(minU, p.dot(right) / d);
                    maxU = Math.max(maxU, p.dot(right) / d);
                    minV = Math.min(minV, p.dot(up) / d);
                    maxV = Math.max(maxV, p.dot(up) / d);
                    depth = Math.min(depth, d);
                }
            }
        }
    }

    private List<Panel> panels(Vector3f look) {
        List<Panel> panels = new ArrayList<>();
        for (int i = 0; i + 3 < vertices.size(); i += 4) {
            Vector3f[] quad = {vertices.get(i), vertices.get(i + 1), vertices.get(i + 2), vertices.get(i + 3)};
            Panel home = panels.stream().filter(panel -> panel.touches(quad)).findFirst().orElse(null);
            if (home == null) panels.add(home = new Panel());
            home.quads.add(quad);
        }
        panels.forEach(Panel::measure);
        panels.sort(Comparator.comparingDouble((Panel panel) -> panel.forward.dot(look)).reversed()); // 正面の画面から点く
        return panels;
    }

    void draw(MultiBufferSource.BufferSource buffers, Vector3f look, float t) {
        List<Panel> panels = panels(look);
        VertexConsumer out = buffers.getBuffer(RenderType.debugQuads());
        for (int i = 0; i < panels.size(); i++) {
            Panel panel = panels.get(i);
            float since = t - FIRST_OPEN - Math.min(i, 5) * STAGGER; // このパネルが点き始めてからの tick
            if (since >= 18) continue;
            for (Vector3f[] quad : panel.quads) paint(out, panel, quad, t, since);
        }
        buffers.endBatch();
    }

    private static void paint(VertexConsumer out, Panel panel, Vector3f[] quad, float t, float since) {
        for (int x = 0; x < CELLS; x++) {
            for (int y = 0; y < CELLS; y++) {
                // 色は頂点ごとに決めて面内をなめらかに繋ぐ（マス単位だと斜めの面で線がギザギザになる）
                for (int[] corner : CORNERS) {
                    Vector3f p = at(quad, (x + corner[0]) / (float) CELLS, (y + corner[1]) / (float) CELLS);
                    float d = Math.max(0.05F, p.dot(panel.forward));
                    float a = (p.dot(panel.right) / d - panel.minU) / (panel.maxU - panel.minU) * 2 - 1;
                    float b = (p.dot(panel.up) / d - panel.minV) / (panel.maxV - panel.minV) * 2 - 1;
                    vertex(out, p, color(a, b, t, since));
                }
            }
        }
    }
    /** a, b はパネル内の位置（-1〜1、b は上が +）。戻り値は ARGB。 */
    private static int color(float a, float b, float t, float since) {
        boolean scan = Mth.frac(b * 5 - t * 0.12F) < 0.35F; // ゆっくり流れる走査線
        if (since < 3) { // 待機画面
            float sweep = 1 - Mth.frac(t / 14) * 2; // 上から下へ掃く帯
            int base = Math.abs(b - sweep) < 0.06F ? 0xFF0E3A38 : scan ? 0xFF06181A : 0xFF020A0C;
            boolean line = since >= 0 && Math.abs(b) < 0.05F && Math.abs(a) < since / 3 + 0.05F;
            return line ? 0xFFE8FFFF : base;
        }
        if (since < 9) { // 線から上下へ開く
            float open = (float) Mth.smoothstep((since - 3) / 6);
            float edge = Math.abs(b) - open;
            if (edge > 0.07F) return scan ? 0xFF06181A : 0xFF020A0C;
            if (edge > -0.07F) return 0xFFB8FFFF;
            return argb(0.65F * (1 - open) + 0.25F, 0x9FF5F5);
        }
        float fade = 1 - (since - 9) / 9; // 映った後に残る色味と走査線
        return argb((scan ? 0.3F : 0.12F) * fade, 0x35E0E0);
    }

    private static Vector3f at(Vector3f[] quad, float u, float v) {
        Vector3f top = new Vector3f(quad[0]).lerp(quad[1], u);
        return top.lerp(new Vector3f(quad[3]).lerp(quad[2], u), v);
    }

    private static void vertex(VertexConsumer out, Vector3f p, int color) {
        out.addVertex(p.x * 0.998F, p.y * 0.998F, p.z * 0.998F).setColor(color); // わずかに手前へ（ちらつき防止）
    }

    private static int argb(float alpha, int rgb) {
        return (int) (Mth.clamp(alpha, 0, 1) * 255) << 24 | rgb;
    }

}
