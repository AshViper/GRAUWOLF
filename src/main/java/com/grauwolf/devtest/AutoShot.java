package com.grauwolf.devtest;

import com.mojang.logging.LogUtils;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** 開発専用: gameDirectory に autoshot.txt があるときだけ台本を実行して終了する。jar には含めない。 */
@EventBusSubscriber(modid = "grauwolf", value = Dist.CLIENT)
public final class AutoShot {
    private static final Logger LOG = LogUtils.getLogger();
    private static Deque<String> script;
    private static boolean checked, creating;
    private static int wait = 60;
    private static KeyMapping held;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!checked) {
            checked = true;
            Path file = mc.gameDirectory.toPath().resolve("autoshot.txt");
            if (Files.exists(file)) {
                try {
                    script = new ArrayDeque<>(Files.readAllLines(file));
                } catch (IOException e) {
                    LOG.error("[autoshot] cannot read {}", file, e);
                }
            }
        }
        if (script == null) return;
        mc.getToasts().clear();
        if (!creating) {
            if (mc.screen instanceof TitleScreen) {
                creating = true;
                // 毎回同じ条件の平らな新規ワールド（runner が前回分を消す）
                mc.createWorldOpenFlows().createFreshLevel("autoshot",
                        new LevelSettings("autoshot", GameType.CREATIVE, false, Difficulty.EASY, true,
                                new GameRules(), WorldDataConfiguration.DEFAULT),
                        new WorldOptions(1L, false, false),
                        access -> access.registryOrThrow(Registries.WORLD_PRESET)
                                .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                        mc.screen);
            }
            return;
        }
        if (mc.player == null || mc.getSingleplayerServer() == null) return;
        // 裏に回った窓がポーズ画面を出すと、撮影も射撃もできない
        if (mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen) mc.setScreen(null);
        if (wait > 0) {
            wait--;
            return;
        }
        if (held != null) {
            held.setDown(false);
            held = null;
        }
        String line = script.poll();
        if (line == null) {
            LOG.info("[autoshot] DONE");
            script = null;
            mc.stop();
            return;
        }
        line = line.strip();
        if (line.isEmpty() || line.startsWith("#")) return;
        LOG.info("[autoshot] > {}", line);
        try {
            run(mc, line);
        } catch (RuntimeException e) {
            LOG.error("[autoshot] FAIL {}", line, e);
        }
    }

    // 音は画面に写らないので、鳴った機体の SE をログに残す
    @SubscribeEvent
    public static void onSound(net.neoforged.neoforge.client.event.sound.PlaySoundEvent event) {
        if (script == null || event.getSound() == null) return;
        var id = event.getSound().getLocation();
        if (id.getNamespace().equals("grauwolf")) LOG.info("[autoshot] SOUND {} t={}", id.getPath(), Minecraft.getInstance().level.getGameTime());
    }

    private static void run(Minecraft mc, String line) {
        if (line.startsWith("/")) {
            command(mc, line);
            return;
        }
        String[] a = line.split("\\s+");
        switch (a[0]) {
            case "wait" -> wait = Integer.parseInt(a[1]);
            case "shot" -> {
                Screenshot.grab(mc.gameDirectory, a[1] + ".png", mc.getMainRenderTarget(), c -> {});
                wait = 5;
            }
            case "key" -> {
                held = key(mc, a[1]);
                held.setDown(true);
                KeyMapping.click(held.getKey());
                wait = a.length > 2 ? Integer.parseInt(a[2]) : 2;
            }
            // 押しっぱなしのまま次の手順へ（長押し詠唱の途中を撮る）
            case "down" -> {
                KeyMapping key = key(mc, a[1]);
                key.setDown(true);
                KeyMapping.click(key.getKey());
            }
            case "up" -> key(mc, a[1]).setDown(false);
            case "camera" -> mc.options.setCameraType(switch (a[1]) {
                case "back" -> CameraType.THIRD_PERSON_BACK;
                case "front" -> CameraType.THIRD_PERSON_FRONT;
                default -> CameraType.FIRST_PERSON;
            });
            // 騎乗中は /tp すると降りてしまうので、向きは直接変える
            case "look" -> {
                mc.player.setYRot(Float.parseFloat(a[1]));
                mc.player.setXRot(Float.parseFloat(a[2]));
            }
            // TaCZ のリロードキーは生の入力を見るので、直接呼ぶ
            case "reload" -> {
                try {
                    Class<?> type = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator");
                    Object op = type.getMethod("fromLocalPlayer", net.minecraft.client.player.LocalPlayer.class).invoke(null, mc.player);
                    type.getMethod("reload").invoke(op);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
            case "hud" -> mc.options.hideGui = a[1].equals("off");
            case "hitbox" -> mc.getEntityRenderDispatcher().setRenderHitBoxes(a[1].equals("on"));
            default -> throw new IllegalArgumentException("unknown step " + a[0]);
        }
    }

    private static KeyMapping key(Minecraft mc, String name) {
        return List.of(mc.options.keyMappings).stream().filter(k -> k.getName().equals(name))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("no key " + name));
    }

    private static void command(Minecraft mc, String line) {
        var server = mc.getSingleplayerServer();
        var id = mc.player.getUUID();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(id);
            // 結果と失敗はチャットでなくログへ（画面に写り込ませない）
            CommandSource log = new CommandSource() {
                public void sendSystemMessage(Component c) { LOG.info("[autoshot]   {}", c.getString()); }
                public boolean acceptsSuccess() { return true; }
                public boolean acceptsFailure() { return true; }
                public boolean shouldInformAdmins() { return false; }
            };
            server.getCommands().performPrefixedCommand(
                    player.createCommandSourceStack().withSource(log).withPermission(4), line);
        });
        wait = 2;
    }
}
