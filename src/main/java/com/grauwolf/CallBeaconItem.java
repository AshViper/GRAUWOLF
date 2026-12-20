package com.grauwolf;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 狙った地点へ上空から機体を投下させる。サバイバルでは設計図が 1 枚要る。 */
public class CallBeaconItem extends Item {
    private static final double RANGE = 64;
    private static final int COOLDOWN = 600; // 30 秒
    private static final int HEIGHT = 80;    // 光点 2 秒 + 降下約 2 秒

    public CallBeaconItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        // クリエイティブは設計図なしで呼べる
        int blueprint = player.getInventory().findSlotMatchingItem(new ItemStack(Grauwolf.BLUEPRINT.get()));
        if (!player.hasInfiniteMaterials() && blueprint < 0) return fail(player, stack, "message.grauwolf.call.no_blueprint");
        GrauwolfEntity mech = Grauwolf.K7.get().create(level);
        if (mech == null || !(player.pick(RANGE, 1, false) instanceof BlockHitResult hit)
                || hit.getType() == HitResult.Type.MISS) {
            return fail(player, stack, "message.grauwolf.call.no_target");
        }
        BlockPos pos = hit.getBlockPos().relative(hit.getDirection());
        Vec3 at = Vec3.atBottomCenterOf(pos);
        mech.moveTo(at.x, at.y, at.z, player.getYRot() + 180, 0); // 呼んだ人の方を向いて降りる
        mech.setYHeadRot(mech.getYRot());
        mech.setYBodyRot(mech.getYRot());
        if (!level.noCollision(mech)) return fail(player, stack, "message.grauwolf.call.no_space");
        mech.deploy(level, HEIGHT);
        mech.deployFromOrbit();
        level.addFreshEntity(mech);
        if (!player.hasInfiniteMaterials()) player.getInventory().removeItem(blueprint, 1);
        level.playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, player.getSoundSource(), 1, 1.6F);
        player.displayClientMessage(Component.translatable("message.grauwolf.call.incoming"), true);
        player.getCooldowns().addCooldown(this, COOLDOWN);
        return InteractionResultHolder.consume(stack);
    }

    private static InteractionResultHolder<ItemStack> fail(Player player, ItemStack stack, String key) {
        player.displayClientMessage(Component.translatable(key), true);
        return InteractionResultHolder.fail(stack);
    }
}
