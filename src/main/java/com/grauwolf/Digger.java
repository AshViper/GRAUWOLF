package com.grauwolf;

import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;

/** ツルハシを持った機体の一括採掘。視線の先を中心に、視線と直角な幅 7×高さ 9 を掘る（下りや斜めもそのまま）。 */
final class Digger {
    private static final int DEPTH = 2; // 1 振りで進むブロック数
    private static final double HALF_WIDTH = 3.5, HALF_HEIGHT = 4.5; // 高さは機体（8.4）が通れる分
    private static final double REACH = 16;

    static void dig(GrauwolfEntity mech, Player pilot) {
        if (!(mech.level() instanceof ServerLevel level) || !(pilot instanceof ServerPlayer player)) return;
        ItemStack tool = mech.getMainHandItem();
        if (!(player.pick(REACH, 1, false) instanceof BlockHitResult hit) || hit.getType() == HitResult.Type.MISS) return;
        Vec3 look = player.getViewVector(1);
        Vec3 right = Vec3.directionFromRotation(0, player.getYRot() + 90);
        Vec3 up = right.cross(look);
        BlockPos center = hit.getBlockPos();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-7, -7, -7), center.offset(7, 7, 7))) {
            Vec3 to = Vec3.atLowerCornerOf(pos.subtract(center));
            double ahead = to.dot(look);
            if (Math.abs(to.dot(right)) >= HALF_WIDTH || Math.abs(to.dot(up)) >= HALF_HEIGHT
                    || ahead < -0.5 || ahead >= DEPTH - 0.5) continue;
            if (tool.isEmpty()) return;
            BlockState state = level.getBlockState(pos);
            if (state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(state)) continue;
            if (breakBlock(level, player, pos, state, tool) && !player.isCreative()) tool.hurtAndBreak(1, level, player, item -> {});
        }
    }

    /** 素手のパンチ。機体の正面にある木材系と草・葉・花を、機体の高さ分まとめて壊す。 */
    static void smash(GrauwolfEntity mech, Player pilot, Vec3 forward, double reach, double halfWidth) {
        if (!(mech.level() instanceof ServerLevel level) || !(pilot instanceof ServerPlayer player)) return;
        int feet = Mth.ceil(mech.getY() - 0.01); // 足元の床は壊さない
        int r = Mth.ceil(reach);
        BlockPos base = BlockPos.containing(mech.getX(), feet, mech.getZ());
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-r, 0, -r), base.offset(r, Mth.ceil(mech.getBbHeight()) - 1, r))) {
            double x = pos.getX() + 0.5 - mech.getX(), z = pos.getZ() + 0.5 - mech.getZ();
            double ahead = x * forward.x + z * forward.z;
            if (ahead < 0 || ahead > reach || Math.abs(x * forward.z - z * forward.x) > halfWidth) continue;
            BlockState state = level.getBlockState(pos);
            if (state.is(BlockTags.MINEABLE_WITH_AXE) || state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS)
                    || state.canBeReplaced()) {
                breakBlock(level, player, pos, state, ItemStack.EMPTY);
            }
        }
    }

    /** TaCZ の LMG（mg）と狙撃銃（sniper）の弾は、当たったブロックを壊す。任意依存なのでイベントはリフレクションで受ける。 */
    @SuppressWarnings("unchecked")
    static void registerBulletBreaking() {
        if (!ModList.get().isLoaded("tacz")) return;
        try {
            Class<Event> type = (Class<Event>) Class.forName("com.tacz.guns.api.event.server.AmmoHitBlockEvent");
            Method getAmmo = type.getMethod("getAmmo"), getHit = type.getMethod("getHitResult");
            Method getGunId = getAmmo.getReturnType().getMethod("getGunId");
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, type, event -> {
                try {
                    Projectile bullet = (Projectile) getAmmo.invoke(event);
                    if (!(bullet.level() instanceof ServerLevel level)) return;
                    Entity owner = bullet.getOwner();
                    if (owner instanceof GrauwolfEntity mech) owner = mech.getControllingPassenger();
                    if (!(owner instanceof ServerPlayer player)) return;
                    String gun = MechGun.type((ResourceLocation) getGunId.invoke(bullet));
                    if (!gun.equals("mg") && !gun.equals("sniper")) return;
                    BlockPos pos = ((BlockHitResult) getHit.invoke(event)).getBlockPos();
                    breakBlock(level, player, pos, level.getBlockState(pos), ItemStack.EMPTY);
                } catch (ReflectiveOperationException e) {
                    com.mojang.logging.LogUtils.getLogger().warn("TaCZ の弾の着弾を処理できません", e);
                }
            });
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の弾でブロックを壊せません", e);
        }
    }

    // チェストなどの中身があるブロック、岩盤、液体、保護されたブロックは残す
    private static boolean breakBlock(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, ItemStack tool) {
        if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0 || state.liquid()
                || !level.mayInteract(player, pos) || !player.mayBuild()
                || CommonHooks.fireBlockBreak(level, player.gameMode.getGameModeForPlayer(), player,
                        pos.immutable(), state).isCanceled()) return false;
        if (!player.isCreative()) {
            // 操縦中は足元の落とし物を拾いにくいので、直接持ち物へ。入らない分は落とす
            for (ItemStack drop : Block.getDrops(state, level, pos, null, player, tool)) {
                if (!player.getInventory().add(drop)) Block.popResource(level, pos, drop);
            }
            state.spawnAfterBreak(level, pos.immutable(), tool, true);
        }
        level.destroyBlock(pos, false, player);
        return true;
    }
}
