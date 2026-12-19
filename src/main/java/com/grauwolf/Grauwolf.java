package com.grauwolf;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.DeferredSpawnEggItem;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(Grauwolf.MODID)
public class Grauwolf {
    public static final String MODID = "grauwolf";

    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);

    // 全高 8.4m。当たり判定は正方形しか持てないので、幅は胴と腕の中間
    public static final DeferredHolder<EntityType<?>, EntityType<GrauwolfEntity>> K7 = ENTITIES.register("k7_grauwolf",
            () -> EntityType.Builder.of(GrauwolfEntity::new, MobCategory.MISC)
                    .sized(3.5F, 8.4F)
                    .eyeHeight(6.8F)
                    .clientTrackingRange(10)
                    .build("k7_grauwolf"));

    public static final DeferredItem<Item> SPAWN_EGG = ITEMS.register("k7_grauwolf_spawn_egg",
            () -> new DeferredSpawnEggItem(K7, 0x4F4E2E, 0x35E0E0, new Item.Properties()));

    public Grauwolf(IEventBus bus) {
        ENTITIES.register(bus);
        ITEMS.register(bus);
        bus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1")
                .playToServer(PilotPayload.TYPE, PilotPayload.CODEC, PilotPayload::handle));
        // バニラの Shift 降車は止める（Shift は機体のしゃがみ）。サーバー側だけで止めないと表示がずれる
        NeoForge.EVENT_BUS.addListener((EntityMountEvent e) -> {
            if (e.isDismounting() && !e.getLevel().isClientSide && e.getEntityBeingMounted() instanceof GrauwolfEntity mech
                    && mech.isAlive() && e.getEntityMounting() instanceof Player pilot && pilot.isAlive()
                    && pilot.isShiftKeyDown() && !mech.dismounting) {
                e.setCanceled(true);
            }
        });
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(K7.get(), GrauwolfEntity.createAttributes().build()));
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.SPAWN_EGGS) e.accept(SPAWN_EGG.get());
        });
    }
}
