package com.grauwolf;

import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.effect.MobEffectCategory;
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
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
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
                    .fireImmune()
                    .clientTrackingRange(10)
                    .build("k7_grauwolf"));

    public static final DeferredItem<Item> SPAWN_EGG = ITEMS.register("k7_grauwolf_spawn_egg",
            () -> new DeferredSpawnEggItem(K7, 0x4F4E2E, 0x35E0E0, new Item.Properties()));

    // ビーコンで呼ぶたびに 1 枚消費する
    public static final DeferredItem<Item> BLUEPRINT = ITEMS.registerSimpleItem("k7_blueprint");

    public static final DeferredItem<Item> CALL_BEACON = ITEMS.register("call_beacon",
            () -> new CallBeaconItem(new Item.Properties().stacksTo(1)));

    // 機体の部品。用途があるのは燃料セルと修理キットだけ
    public static final java.util.List<DeferredItem<Item>> PARTS = java.util.stream.Stream.of(
                    "cable", "core", "fuel_cell", "frame", "repair_kit", "sensor", "actuator", "armor_plate", "glass")
            .map(ITEMS::registerSimpleItem).toList();

    public static Item part(String name) {
        return PARTS.stream().filter(p -> p.getId().getPath().equals(name)).findFirst().orElseThrow().get();
    }

    public static final java.util.Map<Stickers, DeferredItem<Item>> STICKERS = new java.util.EnumMap<>(Stickers.class);

    static {
        for (Stickers s : Stickers.values()) {
            STICKERS.put(s, ITEMS.register("sticker_" + s.id(), () -> new Stickers.StickerItem(s)));
        }
    }

    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, MODID);
    // 投下の演出用。見た目は client/FxParticle
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> ORB = particle("orb");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> BEAM = particle("beam");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> MARKER = particle("marker");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> BURST = particle("burst");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> BURST_SMOKE = particle("burst_smoke");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> GROUND_WAVE = particle("ground_wave");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> JET = particle("jet");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> DUST = particle("dust");

    private static DeferredHolder<ParticleType<?>, SimpleParticleType> particle(String name) {
        return PARTICLES.register(name, () -> new SimpleParticleType(true));
    }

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

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(MODID, name)));
    }

    public Grauwolf(IEventBus bus) {
        SOUNDS.register(bus);
        PARTICLES.register(bus);
        ENTITIES.register(bus);
        ITEMS.register(bus);
        bus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1")
                .playToServer(PilotPayload.TYPE, PilotPayload.CODEC, PilotPayload::handle)
                .playToServer(MuzzlePayload.TYPE, MuzzlePayload.CODEC, MuzzlePayload::handle));
        Digger.registerBulletBreaking();
        // TaCZ の弾は撃ち手の目から出るので、銃口へ移す
        NeoForge.EVENT_BUS.addListener((EntityJoinLevelEvent e) -> {
            if (!e.getLevel().isClientSide && e.getEntity() instanceof Projectile bullet
                    && bullet.getOwner() instanceof GrauwolfEntity mech) mech.fromMuzzle(bullet);
        });
        // 機体の銃と投げ物は 4 倍（ダメージは TaCZ 側で決まるので受ける側で掛ける）。自爆で自分と操縦者が受ける分はそのまま
        NeoForge.EVENT_BUS.addListener((LivingIncomingDamageEvent e) -> {
            if (e.getSource().getEntity() instanceof GrauwolfEntity mech && e.getEntity() != mech
                    && e.getEntity().getVehicle() != mech) {
                e.setAmount(e.getAmount() * GrauwolfEntity.WEAPON_MULTIPLIER);
            }
        });
        // 機体と操縦者には外からのデバフ（有害な状態効果）を付けさせない
        NeoForge.EVENT_BUS.addListener((MobEffectEvent.Applicable e) -> {
            if (e.getEffectInstance().getEffect().value().getCategory() == MobEffectCategory.HARMFUL
                    && (e.getEntity() instanceof GrauwolfEntity || e.getEntity().getVehicle() instanceof GrauwolfEntity)) {
                e.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
            }
        });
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
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) e.accept(CALL_BEACON.get());
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) e.accept(BLUEPRINT.get());
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) PARTS.forEach(item -> e.accept(item.get()));
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) STICKERS.values().forEach(item -> e.accept(item.get()));
        });
    }
}
