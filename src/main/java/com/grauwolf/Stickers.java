package com.grauwolf;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ステッカー 20 種。幅と高さは textures/entity/sticker/ の画像の大きさ（縦横比に使う）。 */
public enum Stickers {
    UNIT_NUMBER(134, 115, DyeColor.WHITE, DyeColor.BLACK),
    K7_MARKING(127, 88, DyeColor.BLACK),
    WOLF_HEAD(134, 122, DyeColor.GRAY),
    WARNING(118, 110, DyeColor.YELLOW),
    CAUTION_HOT(132, 93, DyeColor.ORANGE),
    KILL_TALLY(137, 99, DyeColor.BLACK, DyeColor.RED),
    ACE_STAR(130, 131, DyeColor.WHITE, DyeColor.RED),
    SHARK_TEETH(166, 134, DyeColor.RED, DyeColor.WHITE, DyeColor.BLACK),
    CHECKERED_STRIPE(230, 57, DyeColor.WHITE, DyeColor.GRAY),
    RED_STRIPE(252, 56, DyeColor.RED),
    HAZARD_STRIPES(252, 52, DyeColor.YELLOW, DyeColor.BLACK),
    NO_STEP(184, 76, DyeColor.WHITE),
    RESCUE_ARROW(213, 85, DyeColor.RED, DyeColor.YELLOW),
    CYAN_ROUNDEL(141, 142, DyeColor.CYAN),
    SKULL(114, 151, DyeColor.LIGHT_GRAY),
    LIGHTNING(82, 148, DyeColor.LIGHT_BLUE),
    GRAUWOLF_TEXT(198, 70, DyeColor.GRAY, DyeColor.RED),
    CHERRY_BLOSSOM(123, 142, DyeColor.PINK),
    EYE_EMBLEM(146, 134, DyeColor.CYAN, DyeColor.BLACK),
    RETRO_GIRL(108, 164, DyeColor.MAGENTA);

    /** 右クリックで空いている順に貼る。 */
    public static final List<String> SLOTS =
            List.of("chest", "shoulder_left", "shoulder_right", "leg_left", "leg_right", "back");

    public final int width, height;
    public final List<DyeColor> dyes;

    Stickers(int width, int height, DyeColor... dyes) {
        this.width = width;
        this.height = height;
        this.dyes = List.of(dyes);
    }

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public static Stickers byId(String id) {
        for (Stickers s : values()) if (s.id().equals(id)) return s;
        return null;
    }

    /** "chest=skull;back=warning" を貼った順の表にする。知らない名前は捨てる。 */
    public static Map<String, Stickers> parse(String data) {
        Map<String, Stickers> map = new LinkedHashMap<>();
        for (String entry : data.split(";")) {
            String[] pair = entry.split("=");
            if (pair.length == 2 && SLOTS.contains(pair[0]) && byId(pair[1]) != null) map.put(pair[0], byId(pair[1]));
        }
        return map;
    }

    public static String format(Map<String, Stickers> map) {
        StringBuilder out = new StringBuilder();
        map.forEach((slot, s) -> out.append(out.isEmpty() ? "" : ";").append(slot).append('=').append(s.id()));
        return out.toString();
    }

    public static class StickerItem extends Item {
        public final Stickers sticker;

        public StickerItem(Stickers sticker) {
            super(new Item.Properties().stacksTo(1));
            this.sticker = sticker;
        }
    }
}
