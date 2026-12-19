package com.grauwolf;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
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
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper;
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

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, MODID);
    public static final DeferredHolder<SoundEvent, SoundEvent> JUMP = sound("jump");
    public static final DeferredHolder<SoundEvent, SoundEvent> JUMP_LAND = sound("jump_land");
    public static final DeferredHolder<SoundEvent, SoundEvent> HURT = sound("hurt");
    public static final DeferredHolder<SoundEvent, SoundEvent> DESTROY = sound("destroy");
    public static final DeferredHolder<SoundEvent, SoundEvent> THRUSTER = sound("thruster");
    public static final DeferredHolder<SoundEvent, SoundEvent> LAND = sound("land");
    public static final DeferredHolder<SoundEvent, SoundEvent> LAND_METAL = sound("land_metal");
    public static final DeferredHolder<SoundEvent, SoundEvent> SERVO = sound("servo");
    public static final DeferredHolder<SoundEvent, SoundEvent> GRAB = sound("grab");
    public static final DeferredHolder<SoundEvent, SoundEvent> HATCH_OPEN = sound("hatch_open");
    public static final DeferredHolder<SoundEvent, SoundEvent> HATCH_CLOSE = sound("hatch_close");
    public static final DeferredHolder<SoundEvent, SoundEvent> BOOT = sound("boot");
    public static final DeferredHolder<SoundEvent, SoundEvent> STEP = sound("step");
    public static final DeferredHolder<SoundEvent, SoundEvent> PUNCH_SWING = sound("punch_swing");
    public static final DeferredHolder<SoundEvent, SoundEvent> PUNCH_HIT = sound("punch_hit");

    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_PILOT = sound("voice_pilot");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_READY = sound("voice_ready");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_DISMOUNT = sound("voice_dismount");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_DROP = sound("voice_drop");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_HATCH = sound("voice_hatch");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_DAMAGE = sound("voice_damage");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_WARNING = sound("voice_warning");
    public static final DeferredHolder<SoundEvent, SoundEvent> VOICE_CRITICAL = sound("voice_critical");

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(MODID, name)));
    }

    public Grauwolf(IEventBus bus) {
        SOUNDS.register(bus);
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
        // 機体のリロードは操縦者の持ち物から弾を使う
        bus.addListener((RegisterCapabilitiesEvent e) -> e.registerEntity(Capabilities.ItemHandler.ENTITY, K7.get(),
                (mech, context) -> mech.getControllingPassenger() instanceof Player pilot
                        ? new PlayerMainInvWrapper(pilot.getInventory()) : null));
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(K7.get(), GrauwolfEntity.createAttributes().build()));
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.SPAWN_EGGS) e.accept(SPAWN_EGG.get());
        });
    }
}
