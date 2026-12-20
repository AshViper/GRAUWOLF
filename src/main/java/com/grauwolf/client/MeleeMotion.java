package com.grauwolf.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.grauwolf.GrauwolfEntity;
import com.grauwolf.PackWeapons;
import java.io.Reader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.cache.object.GeoBone;

/**
 * LesRaisins Tactical Equipements（lrtactical）の近接武器を持つ時は、その三人称の振り（player_animator 形式）で両腕を動かす。
 * ファイルは同梱せず、導入されている MOD から読む。脚と当たりの tick は機体の剣の振りのまま。
 */
final class MeleeMotion {
    private static final ResourceLocation FILE =
            ResourceLocation.fromNamespaceAndPath("lrtactical", "player_animator/melee/baseball_bat.json");
    /** 1 段ごとの曲名と、当たる瞬間の秒。 */
    private record Swing(String name, float hit) {
    }

    private static final Map<String, Swing> SWINGS = Map.of(
            "slash", new Swing("melee_upper", 0.15F),
            "slash_back", new Swing("melee_upper2", 0.15F),
            "stab", new Swing("melee_upper3", 0.65F));
    private static final Map<String, Swing> KNIFE = Map.of(
            "slash", new Swing("knife1", 0.18F), "slash_back", new Swing("knife2", 0.18F), "stab", new Swing("knife3", 0.35F));
    private static final Map<String, Swing> THROW = Map.of("slash", new Swing("throw", 0.4F));
    // 閃光盾の腕。{右肩 xyz, 右肘 x}（度、骨の向きそのもの）。握りが胴の前に来るように逆算した値
    private static final float[] CARRY = {12, 34, 40, 67}, SHIELD_GUARD = {29, 12, -23, 52},
            WINDUP = {-17, -16, -6, 113}, BASH = {77, 26, 19, 3};
    private static final Vector3f SUPPORT = new Vector3f(27, 3, 47); // 構えは左手も盾の裏に添える
    private static final float SUPPORT_ELBOW = 33;
    private static final Vector3f GUARD = new Vector3f(-75, -35, 0); // バニラの盾
    // lrtactical の三人称の振りは 1 種類だけなので、短剣と投てきはここで持つ。右腕・左腕の順で {秒, x, y, z}（度、x が負で前）
    private static final Map<String, List<TreeMap<Float, Vector3f>>> OWN = Map.of(
            "knife1", List.of(track(0, -50, 0, 0, 0.1F, -110, 55, 25, 0.18F, -75, -55, -15, 0.35F, -50, 0, 0), track(0, -60, 25, 0)),
            "knife2", List.of(track(0, -50, 0, 0, 0.1F, -90, -60, -25, 0.18F, -100, 55, 25, 0.35F, -50, 0, 0), track(0, -60, 25, 0)),
            "knife3", List.of(track(0, -50, 0, 0, 0.25F, 15, 15, 0, 0.35F, -100, -10, 0, 0.55F, -100, -10, 0, 0.8F, -50, 0, 0),
                    track(0, -60, 25, 0)),
            "throw", List.of(track(0, -60, 0, 0, 0.3F, -215, 0, 20, 0.4F, -100, -5, 0, 0.55F, -25, -15, 0, 0.8F, -20, 0, 0),
                    track(0, -40, 0, 0, 0.3F, -90, 20, 0, 0.6F, 10, 0, 0)));

    private static TreeMap<Float, Vector3f> track(float... k) {
        TreeMap<Float, Vector3f> keys = new TreeMap<>();
        for (int i = 0; i < k.length; i += 4) keys.put(k[i], new Vector3f(k[i + 1], k[i + 2], k[i + 3]));
        return keys;
    }

    // 機体の剣の振りで当たる tick と終わる tick（GrauwolfEntity の 9 と 18 を近接の速さ 0.67 で延ばした値）
    private static final float HIT_TICK = 13, END_TICK = 27;

    private record Playing(String anim, double start) {
    }

    private static final Map<GrauwolfEntity, Playing> PLAYING = new WeakHashMap<>();
    private static final Map<String, TreeMap<Float, Vector3f>> CACHE = new HashMap<>();
    private static JsonObject animations;
    private static Object loadedFrom;

    private static TreeMap<Float, Vector3f> keys(String swing, String bone) {
        var manager = Minecraft.getInstance().getResourceManager();
        var resource = manager.getResource(FILE);
        if (resource.isEmpty()) return null;
        if (loadedFrom != resource.get().source()) { // リソースの読み直しに追従する
            try (Reader reader = resource.get().openAsReader()) {
                animations = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("animations");
            } catch (Exception e) {
                com.mojang.logging.LogUtils.getLogger().warn("{} を読めません", FILE, e);
                animations = new JsonObject();
            }
            loadedFrom = resource.get().source();
            CACHE.clear();
        }
        return CACHE.computeIfAbsent(swing + "/" + bone, key -> {
            TreeMap<Float, Vector3f> keys = new TreeMap<>();
            try {
                JsonObject rotation = animations.getAsJsonObject(swing).getAsJsonObject("bones")
                        .getAsJsonObject(bone).getAsJsonObject("rotation");
                for (var entry : rotation.entrySet()) {
                    JsonElement value = entry.getValue();
                    var a = value.isJsonArray() ? value.getAsJsonArray() : value.getAsJsonObject().getAsJsonArray("post");
                    keys.put(Float.parseFloat(entry.getKey()),
                            new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()));
                }
            } catch (RuntimeException e) {
                com.mojang.logging.LogUtils.getLogger().warn("{} の {} {} を読めません", FILE, swing, bone, e);
            }
            return keys;
        });
    }

    /** プレイヤーの腕の角度（度）を機体の骨の向きにする。X と Y は符号が逆。 */
    private static Quaternionf rotation(Vector3f v) {
        return new Quaternionf().rotationZYX(v.z * Mth.DEG_TO_RAD, -v.y * Mth.DEG_TO_RAD, -v.x * Mth.DEG_TO_RAD);
    }

    /** 両手で握る長物（刀など）を振っている間の、左手を柄へ寄せる度合い 0〜1。 */
    static float twoHand(GrauwolfEntity mech, float partialTick) {
        ItemStack held = mech.getMainHandItem();
        Playing playing = PLAYING.get(mech);
        if (playing == null || !PackWeapons.melee(held) || PackWeapons.shortBlade(held) || PackWeapons.flashShield(held)) return 0;
        float tick = (float) (mech.level().getGameTime() + partialTick - playing.start);
        return Mth.clamp(Math.min(tick / 3, (END_TICK - tick) / 6), 0, 1);
    }

    static void apply(GrauwolfEntity mech, GeoBone bone, float partialTick) {
        String name = bone.getName();
        boolean right = name.equals("Rarm") || name.equals("Lower arm") || name.equals("hand");
        boolean left = name.equals("Larm") || name.equals("Lower_arm2") || name.equals("hand3");
        if (!right && !left) return;
        ItemStack held = mech.getMainHandItem();
        boolean thrown = PackWeapons.throwable(held);
        if (PackWeapons.flashShield(held)) {
            flashShield(mech, bone, partialTick);
            return;
        }
        if (mech.guarding() && !mech.punching()) { // 盾を体の前に出す
            if (name.equals("Rarm")) turn(bone, rotation(GUARD), 1);
            else if (right) turn(bone, new Quaternionf(), 1);
            return;
        }
        if (!PackWeapons.melee(held) && !thrown) return;
        AnimationController<?> punch = mech.getAnimatableInstanceCache().getManagerForId(mech.getId())
                .getAnimationControllers().get("punch");
        var current = punch.getCurrentAnimation();
        Swing swing = current == null || !mech.punching() ? null
                : (thrown ? THROW : PackWeapons.shortBlade(held) ? KNIFE : SWINGS).get(current.animation().name());
        if (swing == null) {
            PLAYING.remove(mech);
            return;
        }
        double now = mech.level().getGameTime() + partialTick;
        Playing playing = PLAYING.get(mech);
        if (playing == null || !playing.anim.equals(swing.name)) PLAYING.put(mech, playing = new Playing(swing.name, now));
        float tick = (float) (now - playing.start);
        float hit = thrown ? 9 : HIT_TICK, end = thrown ? 18 : END_TICK; // 投てきは素手の速さで当たり（放す）が来る
        if (tick >= end) return;

        TreeMap<Float, Vector3f> keys = OWN.containsKey(swing.name)
                ? OWN.get(swing.name).get(right ? 0 : 1) : keys(swing.name, right ? "right_arm" : "left_arm");
        if (keys == null || keys.isEmpty()) return;
        // 当たる瞬間が機体の当たりの tick に来るように、前後を別々に伸ばす
        float length = keys.lastKey();
        float time = tick < hit ? swing.hit * tick / hit : Mth.lerp((tick - hit) / (end - hit), swing.hit, length);
        var before = keys.floorEntry(time);
        var after = keys.ceilingEntry(time);
        if (before == null) before = after;
        if (after == null) after = before;
        float span = after.getKey() - before.getKey();
        Quaternionf target = !name.equals("Rarm") && !name.equals("Larm") ? new Quaternionf() // 肘と手首は伸ばす
                : rotation(before.getValue()).slerp(rotation(after.getValue()), span == 0 ? 0 : (time - before.getKey()) / span);

        turn(bone, target, Mth.clamp(Math.min(tick / 3, (end - tick) / 6), 0, 1)); // 出だしと戻りはなじませる
    }

    /** 閃光盾は右手で立てて持つ。待機・歩きは右脇、構え（閃光もこの姿勢）は胸の前、殴りは引いて突き出す。 */
    private static void flashShield(GrauwolfEntity mech, GeoBone bone, float partialTick) {
        String name = bone.getName();
        boolean right = name.equals("Rarm") || name.equals("Lower arm") || name.equals("hand");
        boolean bashing = bashing(mech);
        boolean guard = mech.guarding() && !bashing;
        if (!right) { // 左腕は構えの時だけ添える。他はアニメのまま
            if (!guard) return;
            turn(bone, name.equals("Larm") ? degrees(SUPPORT.x, SUPPORT.y, SUPPORT.z)
                    : name.equals("Lower_arm2") ? degrees(SUPPORT_ELBOW, 0, 0) : new Quaternionf(), 1);
            return;
        }
        Quaternionf target = arm(guard ? SHIELD_GUARD : CARRY, name);
        if (bashing) {
            double now = mech.level().getGameTime() + partialTick;
            Playing playing = PLAYING.get(mech);
            if (playing == null || !playing.anim.equals("bash")) PLAYING.put(mech, playing = new Playing("bash", now));
            float tick = (float) (now - playing.start);
            if (tick < 8) target.slerp(arm(WINDUP, name), tick / 8);
            else if (tick < HIT_TICK) target = arm(WINDUP, name).slerp(arm(BASH, name), (tick - 8) / (HIT_TICK - 8));
            else target = arm(BASH, name).slerp(target, Mth.clamp((tick - 18) / (END_TICK - 18), 0, 1));
        } else PLAYING.remove(mech);
        turn(bone, target, 1);
    }

    private static boolean bashing(GrauwolfEntity mech) {
        var current = mech.getAnimatableInstanceCache().getManagerForId(mech.getId())
                .getAnimationControllers().get("punch").getCurrentAnimation();
        return mech.punching() && current != null && current.animation().name().equals("punch_right");
    }

    /** 盾の表が向く先（度、負で外向き）。脇に提げる間は少し外へ開く。 */
    static float shieldYaw(GrauwolfEntity mech) {
        return mech.guarding() || bashing(mech) ? 0 : -20;
    }

    private static Quaternionf arm(float[] pose, String bone) {
        return bone.equals("Rarm") ? degrees(pose[0], pose[1], pose[2])
                : bone.equals("Lower arm") ? degrees(pose[3], 0, 0) : new Quaternionf();
    }

    private static Quaternionf degrees(float x, float y, float z) {
        return new Quaternionf().rotationZYX(z * Mth.DEG_TO_RAD, y * Mth.DEG_TO_RAD, x * Mth.DEG_TO_RAD);
    }

    private static void turn(GeoBone bone, Quaternionf target, float blend) {
        Quaternionf q = new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), bone.getRotX()).slerp(target, blend);
        Vector3f angles = new Matrix3f().set(q).getEulerAnglesZYX(new Vector3f());
        bone.setRotX(angles.x);
        bone.setRotY(angles.y);
        bone.setRotZ(angles.z);
    }
}
