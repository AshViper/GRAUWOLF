package com.grauwolf.client;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 機体の銃で TaCZ の銃のアニメ（取り出し・しまう・射撃・弾切れ・リロード）を再生する。片手 1 つ。
 * 銃モデルは同じ銃どうしで共有されるので、描く直前に姿勢を掛けて、描いたら消す。手は描かない。
 */
public final class GunAnim {
    public static boolean drawing; // 機体の銃を描いている間だけ true

    private Object display;    // この controller を作った銃の表示データ（リソース再読込で替わる）
    private Object controller; // com.tacz.guns.api.client.animation.AnimationController
    private Object model;
    private int shots;
    private boolean reloading;
    private boolean held;      // 手に持っている（肩に載せている間は false）
    private boolean stowing;
    private String loop, end;  // 1発ずつ込める銃のリロード中だけ loop が非 null
    private boolean caught;    // 弾切れでスライドが下がったまま
    /** 今の描画で TaCZ が銃モデルを置いた位置（描画座標）。BedrockGunModelMixin が入れる。 */
    public static Matrix4f drawn;
    /** リロード中の TaCZ の左手の位置（銃モデルの座標、ブロック）。していなければ null。 */
    Vector3f hand;

    /** 肩に載せた。次に手に取った時は取り出しから。 */
    void stow() {
        held = false;
        hand = null;
    }

    /** 撃った回数とリロードの段階などを見て再生を始め、今の姿勢をモデルに掛ける。 */
    void apply(ItemStack stack, int shots, String reloadPhase, boolean empty, boolean leaving) {
        if (!ModList.get().isLoaded("tacz")) return;
        try {
            if (!load(stack)) return;
            boolean reload = !reloadPhase.isEmpty() && !reloadPhase.equals("NOT_RELOADING");
            if (!held) {
                play("draw");
                this.shots = shots;
            }
            held = true;
            if (leaving && !stowing) play("put_away");
            stowing = leaving;
            reload(stack, reload, reloadPhase);
            if (shots != this.shots && !reload) play("shoot");
            // 弾切れの姿勢は別の段で保ち、撃つ動きの上に重ねる
            if ((empty && !reload) != caught) {
                caught = !caught;
                if (caught) play(1, "static_bolt_caught", "PLAY_ONCE_HOLD");
                else controller.getClass().getMethod("removeAnimation", int.class).invoke(controller, 1);
            }
            this.shots = shots;
            reloading = reload;
            controller.getClass().getMethod("update").invoke(controller);
            hand = reload ? leftHand() : null;
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の銃のアニメを再生できません", e);
            controller = null;
        }
    }

    // TaCZ の銃ごとの Lua がやるアニメ名の選び方を、持っているアニメ名から真似る
    // shortcut: ランダムな別モーション・装填数に応じたループ（m1014 の loop_2、m1866 の loop_end）・mk23 のポンプ版は省く。
    // 必要になったら TaCZ の状態機械そのものを機体用の context で回す
    private void reload(ItemStack stack, boolean reload, String phase) throws ReflectiveOperationException {
        boolean empty = phase.startsWith("EMPTY");
        if (reload && !reloading) {
            var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            String mode = data.getString("GunFireMode").equals("BURST") ? "_semi" : ""; // spas_12 のセミ射撃側
            String intro = first(empty ? "reload_intro_empty" + mode : null, empty ? "reload_empty_intro" + mode : null,
                    "reload_intro" + mode, "reload_intro");
            loop = null;
            if (intro != null) {
                play(0, intro, "PLAY_ONCE_HOLD");
                loop = first("reload_loop" + mode, "reload_loop", "reload_loop_next");
                end = first(empty ? "reload_end_empty" : null, "reload_end" + mode, "reload_end");
            } else {
                String name = empty ? "reload_empty" : "reload_tactical";
                int level = magLevel(stack, data.getString("GunId"));
                play(first(level > 0 ? name + "_xmag_" + level : null, level > 1 ? name + "_xmag_23" : null,
                        level > 0 ? name + "_xmag" : null, name, "reload_empty")); // m320 などは reload_empty だけ
            }
        }
        if (loop == null) return;
        if (!reload || phase.endsWith("FINISHING")) {
            if (end != null) play(end);
            loop = null;
        } else {
            Object runner = controller.getClass().getMethod("getAnimation", int.class).invoke(controller, 0);
            if (runner != null && (boolean) runner.getClass().getMethod("isHolding").invoke(runner)) play(0, loop, "PLAY_ONCE_HOLD");
        }
    }

    // この銃が持っている最初のアニメ名。どれも無ければ null
    private String first(String... names) throws ReflectiveOperationException {
        var contains = controller.getClass().getMethod("containPrototype", String.class);
        for (String name : names) if (name != null && (boolean) contains.invoke(controller, name)) return name;
        return null;
    }

    // 拡張マガジンの段階（0 は無し）
    private static int magLevel(ItemStack stack, String gunId) throws ReflectiveOperationException {
        Optional<?> index = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                .getMethod("getCommonGunIndex", ResourceLocation.class).invoke(null, ResourceLocation.parse(gunId));
        if (index.isEmpty()) return 0;
        Object gunData = index.get().getClass().getMethod("getGunData").invoke(index.get());
        return (int) Class.forName("com.tacz.guns.util.AttachmentDataUtils")
                .getMethod("getMagExtendLevel", ItemStack.class, gunData.getClass()).invoke(null, stack, gunData);
    }

    void clean() {
        if (controller == null) return;
        try {
            model.getClass().getMethod("cleanAnimationTransform").invoke(model);
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の銃のアニメを戻せません", e);
        }
    }

    private boolean load(ItemStack stack) throws ReflectiveOperationException {
        Optional<?> found = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                .getMethod("getGunDisplay", ItemStack.class).invoke(null, stack);
        if (found.isEmpty()) return false;
        if (found.get() == display) return controller != null;
        display = found.get();
        controller = null;
        reloading = held = stowing = caught = false;
        loop = null;
        model = display.getClass().getMethod("getGunModel").invoke(display);
        Object machine = display.getClass().getMethod("getAnimationStateMachine").invoke(display);
        if (model == null || machine == null) return false;
        Object source = machine.getClass().getMethod("getAnimationController").invoke(machine);
        Class<?> type = Class.forName("com.tacz.guns.api.client.animation.AnimationController");
        Class<?> animation = Class.forName("com.tacz.guns.api.client.animation.ObjectAnimation");
        var field = type.getDeclaredField("prototypes");
        field.setAccessible(true);
        // TaCZ の一人称と状態を取り合わないよう、再生器は自前で持つ
        controller = type.getConstructor(List.class, Class.forName("com.tacz.guns.api.client.animation.AnimationListenerSupplier"))
                .newInstance(new ArrayList<>(), model);
        var provide = type.getMethod("providePrototypeIfAbsent", String.class, Supplier.class);
        var copy = animation.getConstructor(animation);
        for (var entry : ((Map<?, ?>) field.get(source)).entrySet()) {
            Supplier<Object> prototype = () -> {
                try {
                    return copy.newInstance(entry.getValue());
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            };
            provide.invoke(controller, entry.getKey(), prototype);
        }
        return true;
    }

    // TaCZ のモデルの左手の位置（銃モデルの座標）
    private Vector3f leftHand() throws ReflectiveOperationException {
        Object part = model.getClass().getMethod("getNode", String.class).invoke(model, "lefthand");
        List<Object> path = new ArrayList<>();
        while (part != null) {
            path.add(part);
            part = part.getClass().getMethod("getParent").invoke(part);
        }
        Collections.reverse(path);
        PoseStack pose = new PoseStack();
        for (Object node : path) node.getClass().getMethod("translateAndRotateAndScale", PoseStack.class).invoke(node, pose);
        return pose.last().pose().getTranslation(new Vector3f());
    }

    private void play(String name) throws ReflectiveOperationException {
        if (name != null) play(0, name, "PLAY_ONCE_STOP");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void play(int track, String name, String how) throws ReflectiveOperationException {
        Class<?> type = controller.getClass();
        if (!(boolean) type.getMethod("containPrototype", String.class).invoke(controller, name)) return;
        Class<? extends Enum> mode = (Class<? extends Enum>) Class.forName("com.tacz.guns.api.client.animation.ObjectAnimation$PlayType");
        type.getMethod("runAnimation", int.class, String.class, mode, float.class)
                .invoke(controller, track, name, Enum.valueOf(mode, how), 0F);
    }
}
