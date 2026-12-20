package com.grauwolf.client;

import com.grauwolf.GrauwolfEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 足の地形追従と段差のならし。低い側の足に合わせて機体ごと下げ、高い側の脚は膝を曲げる。
 * 見た目だけで、当たり判定は動かさない。
 */
final class Legs {
    private static final float SCALE = 1.0875F; // モデルの表示倍率
    private static final String[][] BONES = {{"Thigh", "shin", "foot"}, {"Thigh2", "shin2", "foot2"}};
    private static final Map<GrauwolfEntity, Legs> ALL = new WeakHashMap<>();

    private final float[] ground = new float[2]; // 足ごとの地面の高さ（機体の描画位置基準、ブロック）
    private double height = Double.NaN;          // ならした機体の高さ
    private long last;

    float lift;                                                  // 機体全体を上下させる量（ブロック）
    final Map<String, Float> bend = new HashMap<>();             // ボーンに足す X 回転

    static Legs update(GrauwolfEntity mech, GeoModel<GrauwolfEntity> model, float partialTick) {
        Legs legs = ALL.computeIfAbsent(mech, m -> new Legs());
        legs.solve(mech, model, partialTick);
        return legs;
    }

    private void solve(GrauwolfEntity mech, GeoModel<GrauwolfEntity> model, float partialTick) {
        long now = System.nanoTime();
        float blend = 1 - (float) Math.exp(-(now - last) / 1e9 * 12);
        last = now;
        Vec3 at = mech.getPosition(partialTick);
        // 段の上り下りは位置が一瞬で変わるので、描画だけ遅れて追いかける
        if (!mech.onGround() || !(Math.abs(at.y - height) < 1.6)) height = at.y;
        else height += (at.y - height) * blend;
        float smooth = (float) (height - at.y);

        float yaw = -Mth.rotLerp(partialTick, mech.yBodyRotO, mech.yBodyRot) * Mth.DEG_TO_RAD;
        GeoBone[][] bones = new GeoBone[2][3];
        for (int leg = 0; leg < 2; leg++) {
            for (int i = 0; i < 3; i++) bones[leg][i] = model.getBone(BONES[leg][i]).orElseThrow();
            Vector3f ankle = ankle(bones[leg], 0, 0).mul(SCALE / 16);
            Vec3 foot = at.add(new Vec3(-ankle.x, 0, -ankle.z).yRot(yaw)); // モデルは 180° 回して描かれる
            float target = 0;
            if (mech.onGround()) {
                var hit = mech.level().clip(new ClipContext(foot.add(0, 1.6, 0), foot.add(0, -1.6, 0),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mech));
                // 崖の先まで何も無ければ、足は伸ばさない
                if (hit.getType() != HitResult.Type.MISS) target = (float) Mth.clamp(hit.getLocation().y - at.y, -1, 1);
            }
            ground[leg] += (target - ground[leg]) * blend;
        }

        float drop = Math.min(0, Math.min(ground[0], ground[1]) - smooth);
        lift = smooth + drop;
        for (int leg = 0; leg < 2; leg++) {
            float raise = Mth.clamp(ground[leg] - lift, 0, 1.6F); // 上へずらす足の量
            float[] angle = ik(bones[leg], raise * 16 / SCALE);
            bend.put(BONES[leg][0], angle[0]);
            bend.put(BONES[leg][1], angle[1]);
            bend.put(BONES[leg][2], -angle[0] - angle[1]); // 足裏の向きは変えない
        }
    }

    /** 腿と脛に角度を足した時の足首の位置（モデル px）。 */
    private static Vector3f ankle(GeoBone[] leg, float thigh, float shin) {
        Vector3f point = new Vector3f(leg[2].getPivotX(), leg[2].getPivotY(), leg[2].getPivotZ());
        Vector3f pivot = new Vector3f();
        for (GeoBone bone = leg[2]; bone != null; bone = bone.getParent()) {
            float x = bone.getRotX() + (bone == leg[0] ? thigh : bone == leg[1] ? shin : 0);
            pivot.set(bone.getPivotX(), bone.getPivotY(), bone.getPivotZ());
            if (bone != leg[2]) {
                point.sub(pivot).rotate(new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), x)).add(pivot);
            }
            point.add(-bone.getPosX(), bone.getPosY(), bone.getPosZ());
        }
        return point;
    }

    /** 足首を raise px 持ち上げる腿と脛の角度。ボーンの軸の向きに依存しないよう数値的に解く（減衰最小二乗法）。 */
    private static float[] ik(GeoBone[] leg, float raise) {
        float a = 0, b = 0;
        if (raise < 0.05F) return new float[] {0, 0};
        Vector3f goal = ankle(leg, 0, 0).add(0, raise, 0);
        for (int i = 0; i < 8; i++) {
            Vector3f now = ankle(leg, a, b);
            float ey = goal.y - now.y, ez = goal.z - now.z, h = 0.001F;
            Vector3f da = ankle(leg, a + h, b).sub(now).div(h), db = ankle(leg, a, b + h).sub(now).div(h);
            float aa = da.y * da.y + da.z * da.z + 4, bb = db.y * db.y + db.z * db.z + 4, ab = da.y * db.y + da.z * db.z;
            float ga = da.y * ey + da.z * ez, gb = db.y * ey + db.z * ez, det = aa * bb - ab * ab;
            a = Mth.clamp(a + (bb * ga - ab * gb) / det, -1.4F, 1.4F);
            b = Mth.clamp(b + (aa * gb - ab * ga) / det, -1.4F, 1.4F);
        }
        return new float[] {a, b};
    }
}
