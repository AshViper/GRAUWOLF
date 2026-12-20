package com.grauwolf.client;


import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.grauwolf.MuzzlePayload;
import com.grauwolf.PilotPayload;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.entity.PartEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfControls {
    static final KeyMapping DISMOUNT = new KeyMapping("key.grauwolf.dismount", InputConstants.KEY_LALT,
            "key.categories.grauwolf");
    private static boolean riding;
    static final KeyMapping RELOAD = new KeyMapping("key.grauwolf.reload", InputConstants.KEY_R,
            "key.categories.grauwolf");
    static final KeyMapping OPERATE = new KeyMapping("key.grauwolf.operate", InputConstants.KEY_V,
            "key.categories.grauwolf");
    static final KeyMapping ZOOM = new KeyMapping("key.grauwolf.zoom", InputConstants.KEY_B,
            "key.categories.grauwolf");
    private static boolean useHeld;
    static boolean freeLook;
    private static float freeYaw, freePitch; // 戻る時の視線
    private static boolean sneaking;
    private static boolean trigger;
    private static boolean aiming;
    private static int rightShots, leftShots;
    private static TaczState.CameraRecoil kick;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity mech) {
            mech.dashInput = mc.options.keySprint.isDown();
            mech.jumpInput = mc.options.keyJump.isDown();
            while (DISMOUNT.consumeClick()) PacketDistributor.sendToServer(new PilotPayload(PilotPayload.DISMOUNT));
            // V を押している間はフリー視点。胴と腕は止まり、見回してコックピットを操作できる。離すと元の視線へ
            if (OPERATE.isDown() != freeLook) {
                if (!freeLook) {
                    freeYaw = mc.player.getYRot();
                    freePitch = mc.player.getXRot();
                } else {
                    mc.player.setYRot(freeYaw);
                    mc.player.setXRot(freePitch);
                }
                freeLook = mech.freeLook = !freeLook;
                PacketDistributor.sendToServer(new PilotPayload(freeLook ? PilotPayload.FREE_ON : PilotPayload.FREE_OFF));
            }
            boolean sneak = mc.options.keyShift.isDown();
            if (sneak != sneaking || !riding) {
                sneaking = sneak;
                PacketDistributor.sendToServer(new PilotPayload(sneak ? PilotPayload.SNEAK_ON : PilotPayload.SNEAK_OFF));
            }
            // 撃ったら、その銃の TaCZ の反動を掛け直す
            int right = mech.rightRecoil.shots, left = mech.leftRecoil.shots;
            if (riding && right != rightShots) kick = TaczState.recoil(mech.getMainHandItem());
            if (riding && left != leftShots) kick = TaczState.recoil(mech.getOffhandItem());
            rightShots = right;
            leftShots = left;
            boolean armed = !freeLook && mc.screen == null && !GrauwolfRenderer.gun(mech).isEmpty();
            boolean fire = armed && mc.options.keyAttack.isDown();
            if (!armed) Muzzle.offset = Muzzle.leftOffset = null;
            else if (fire) {
                if (Muzzle.offset != null) PacketDistributor.sendToServer(new MuzzlePayload(Muzzle.offset.toVector3f(), Muzzle.eye.toVector3f(), false));
                if (Muzzle.leftOffset != null) PacketDistributor.sendToServer(new MuzzlePayload(Muzzle.leftOffset.toVector3f(), Muzzle.eye.toVector3f(), true));
            }
            // ツルハシは押している間ずっと振る（サーバーが間隔を決める）
            if (riding && !freeLook && mc.screen == null && mech.mining() && mc.options.keyAttack.isDown()) {
                PacketDistributor.sendToServer(new PilotPayload(PilotPayload.PUNCH));
            }
            if (fire != trigger) {
                trigger = fire;
                PacketDistributor.sendToServer(new PilotPayload(fire ? PilotPayload.TRIGGER_ON : PilotPayload.TRIGGER_OFF));
            }
            if (!mc.options.keyUse.isDown()) useHeld = false;
            if (mc.screen != null || !mc.options.getCameraType().isFirstPerson() || mech.boarding()) Cockpit.target = -1;
            if (Cockpit.target >= 0) mc.gui.setOverlayMessage(Cockpit.caption(), false);
            boolean aim = (armed || !freeLook && mc.screen == null && com.grauwolf.PackWeapons.shield(mech.getMainHandItem()))
                    && mc.options.keyUse.isDown() && Cockpit.target < 0 && !useHeld;
            if (aim != aiming) {
                aiming = aim;
                PacketDistributor.sendToServer(new PilotPayload(aim ? PilotPayload.AIM_ON : PilotPayload.AIM_OFF));
            }
            while (RELOAD.consumeClick()) PacketDistributor.sendToServer(new PilotPayload(PilotPayload.RELOAD));
            while (ZOOM.consumeClick()) PacketDistributor.sendToServer(new PilotPayload(PilotPayload.ZOOM));
            // バニラの「Shiftで降りる」表示を差し替える
            if (!riding) mc.gui.setOverlayMessage(Component.translatable("message.grauwolf.dismount",
                    DISMOUNT.getTranslatedKeyMessage()), false);
            riding = true;
        } else {
            riding = trigger = aiming = freeLook = false;
            kick = null;
            Cockpit.target = -1;
            while (DISMOUNT.consumeClick()) { }
            while (RELOAD.consumeClick()) { }
            while (ZOOM.consumeClick()) { }
        }
    }

    // 本人の上下の視点は tick 間が補間されないので、描画フレームごとに少しずつ回す
    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (kick != null && player != null && !mc.isPaused()) kick.apply(player);
        if (player != null && !mc.isPaused() && player.getVehicle() instanceof GrauwolfEntity mech && mech.boarding()) {
            lookWhileBoarding(player, mech, event.getPartialTick().getGameTimeDeltaTicks());
        }
    }
    // 開いたハッチを見ながら近づき、後半で向き直って腰を下ろす
    private static void lookWhileBoarding(LocalPlayer player, GrauwolfEntity mech, float ticks) {
        float yaw = mech.getYRot();
        float pitch = 0;
        if (mech.boardProgress() < 0.6F) {
            Vec3 to = mech.position().add(0, 4.5, 0).subtract(player.getEyePosition());
            yaw = (float) (Mth.atan2(to.z, to.x) * Mth.RAD_TO_DEG) - 90;
            pitch = (float) (-Mth.atan2(to.y, to.horizontalDistance()) * Mth.RAD_TO_DEG);
        }
        player.setYRot(Mth.approachDegrees(player.getYRot(), yaw, 14 * ticks));
        player.setXRot(Mth.approach(player.getXRot(), pitch, 6 * ticks));
        player.yRotO = player.yHeadRot = player.yHeadRotO = player.getYRot();
        player.xRotO = player.getXRot();
    }

    // 搭乗中の左クリックは、本人の攻撃や採掘ではなく機体のパンチにする
    @SubscribeEvent
    public static void attack(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isAttack() || mc.player == null || !(mc.player.getVehicle() instanceof GrauwolfEntity mech)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        // 機体が銃を持っている時の左クリックは射撃（tick で引き金を送る）
        if (!freeLook && GrauwolfRenderer.gun(mech).isEmpty() && !mech.mining()) PacketDistributor.sendToServer(new PilotPayload(PilotPayload.PUNCH));
    }

    // ボタンやレバーを狙った右クリックは操作にする。押しっぱなしで連打しない
    @SubscribeEvent
    public static void operate(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isUseItem() || mc.player == null || !(mc.player.getVehicle() instanceof GrauwolfEntity)
                || Cockpit.target < 0 && !useHeld) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!useHeld) Cockpit.press();
        useHeld = true;
    }

    // TaCZ は銃を持っている間の右クリックを照準に使うので、機体に持たせる時はこちらで触る
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void giveGun(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isUseItem() || mc.player == null || mc.gameMode == null || mc.player.isPassenger()
                || !(mc.hitResult instanceof EntityHitResult hit)
                || !GrauwolfEntity.isGun(mc.player.getItemInHand(event.getHand()))) return;
        Entity target = hit.getEntity() instanceof PartEntity<?> part ? part.getParent() : hit.getEntity();
        if (!(target instanceof GrauwolfEntity)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        mc.gameMode.interact(mc.player, hit.getEntity(), event.getHand());
    }

    // lrtactical の近接武器は右クリックを強攻撃に使い、上の use まで届かないので、マウス入力の段階で機体に持たせる
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void giveMelee(InputEvent.MouseButton.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() != InputConstants.PRESS || mc.screen != null || mc.player == null || mc.gameMode == null
                || mc.player.isPassenger() || !mc.options.keyUse.matchesMouse(event.getButton())
                || !(mc.hitResult instanceof EntityHitResult hit)
                || !com.grauwolf.PackWeapons.melee(mc.player.getMainHandItem())) return;
        Entity target = hit.getEntity() instanceof PartEntity<?> part ? part.getParent() : hit.getEntity();
        if (!(target instanceof GrauwolfEntity)) return;
        event.setCanceled(true);
        mc.gameMode.interact(mc.player, hit.getEntity(), InteractionHand.MAIN_HAND);
    }

    // 近くの機体の動きと登場の着地で画面を揺らす
    @SubscribeEvent
    public static void shake(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        // 手に掴まれた瞬間の軽い衝撃（乗り込み開始から 10 tick 目）
        if (mc.player.getVehicle() instanceof GrauwolfEntity ride && ride.boarding()) {
            float since = ride.bootTicks((float) event.getPartialTick()) + 26;
            if (since > 0 && since < 8) event.setRoll(event.getRoll() + Mth.sin(since * 1.8F) * 2.5F * (1 - since / 8));
        }
        for (GrauwolfEntity mech : mc.level.getEntitiesOfClass(GrauwolfEntity.class, mc.player.getBoundingBox().inflate(32))) {
            float distance = Math.max(0, 1 - mc.player.distanceTo(mech) / 32);
            float since = mech.tickCount - mech.shakeStart + (float) event.getPartialTick();
            if (since < 10) { // 足音・着地・パンチ・被弾
                float power = mech.shakePower * (1 - since / 10) * distance;
                event.setPitch(event.getPitch() + Mth.sin(since * 2.1F) * power);
                event.setRoll(event.getRoll() + Mth.sin(since * 1.4F) * 0.6F * power);
            }
            float age = mech.impactAge() + (float) event.getPartialTick();
            if (mech.impactAge() < 0 || age > 24) continue;
            float power = (1 - age / 24) * distance;
            event.setPitch(event.getPitch() + Mth.sin(age * 2.3F) * 5 * power);
            event.setRoll(event.getRoll() + Mth.sin(age * 1.7F) * 3 * power);
        }
    }

    // 機体の耐久はモニターに出すので、バニラの乗り物の体力（ハートの列）は消す
    @SubscribeEvent
    public static void hideVehicleHealth(RenderGuiLayerEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getName().equals(VanillaGuiLayers.VEHICLE_HEALTH)
                && mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void camera(CalculateDetachedCameraDistanceEvent event) {
        if (event.getCamera().getEntity().getVehicle() instanceof GrauwolfEntity) event.setDistance(18);
    }
}
