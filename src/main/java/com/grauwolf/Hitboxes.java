package com.grauwolf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 描画モデルの cube を読み、直立としゃがみの 8 頂点 (モデル px、正面は -z) を作る。 */
final class Hitboxes {
    record Cube(Vector3f[] stand, Vector3f[] crouch) {
    }

    // 胴の内側にあって外から当たらないボーン
    private static final Set<String> INTERIOR = Set.of("cockpit", "hatch_monitor", "stick", "throttle");

    static final List<Cube> CUBES = load();

    private static List<Cube> load() {
        JsonObject geo = read("geo/entity/k7_grauwolf.geo.json").getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject pose = read("animations/entity/k7_grauwolf.animation.json")
                .getAsJsonObject("animations").getAsJsonObject("crouch").getAsJsonObject("bones");
        Map<String, JsonObject> bones = new HashMap<>();
        for (JsonElement e : geo.getAsJsonArray("bones")) bones.put(e.getAsJsonObject().get("name").getAsString(), e.getAsJsonObject());
        List<Cube> cubes = new ArrayList<>();
        bones.forEach((name, bone) -> {
            if (INTERIOR.contains(name) || !bone.has("cubes")) return;
            for (JsonElement e : bone.getAsJsonArray("cubes")) {
                JsonObject cube = e.getAsJsonObject();
                cubes.add(new Cube(corners(cube, bone, bones, null), corners(cube, bone, bones, pose)));
            }
        });
        return cubes;
    }

    private static Vector3f[] corners(JsonObject cube, JsonObject bone, Map<String, JsonObject> bones, JsonObject pose) {
        Vector3f origin = vector(cube.get("origin")), size = vector(cube.get("size"));
        size.max(new Vector3f(0.05F)); // 厚さ 0 の面も当たるようにする
        Matrix4f matrix = turn(vector(cube.get("pivot")), vector(cube.get("rotation")), new Vector3f());
        for (JsonObject b = bone; b != null; b = b.has("parent") ? bones.get(b.get("parent").getAsString()) : null) {
            JsonObject anim = pose == null ? null : pose.getAsJsonObject(b.get("name").getAsString());
            Vector3f rotation = vector(b.get("rotation")).add(last(anim, "rotation"));
            matrix = turn(vector(b.get("pivot")), rotation, last(anim, "position")).mul(matrix);
        }
        Vector3f[] out = new Vector3f[8];
        for (int i = 0; i < 8; i++) {
            out[i] = matrix.transformPosition(new Vector3f(
                    origin.x + size.x * (i & 1), origin.y + size.y * (i >> 1 & 1), origin.z + size.z * (i >> 2)));
        }
        return out;
    }

    // GeckoLib と同じ向きの回転 (x と z が逆)
    private static Matrix4f turn(Vector3f pivot, Vector3f degrees, Vector3f move) {
        float rad = (float) Math.PI / 180;
        return new Matrix4f().translate(new Vector3f(pivot).add(move))
                .rotateZYX(-degrees.z * rad, degrees.y * rad, -degrees.x * rad)
                .translate(-pivot.x, -pivot.y, -pivot.z);
    }

    /** アニメーションの最後のキーフレーム。 */
    private static Vector3f last(JsonObject bone, String channel) {
        if (bone == null || !bone.has(channel)) return new Vector3f();
        JsonElement value = bone.get(channel);
        if (value.isJsonObject()) {
            value = value.getAsJsonObject().entrySet().stream()
                    .max((a, b) -> Float.compare(Float.parseFloat(a.getKey()), Float.parseFloat(b.getKey())))
                    .orElseThrow().getValue();
        }
        if (value.isJsonObject()) { // easing 付きのキーフレーム
            JsonObject frame = value.getAsJsonObject();
            value = frame.has("vector") ? frame.get("vector") : frame.get("post");
        }
        return vector(value);
    }

    private static Vector3f vector(JsonElement value) {
        if (value == null) return new Vector3f();
        JsonArray a = value.getAsJsonArray();
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    private static JsonObject read(String path) {
        try (var in = Hitboxes.class.getResourceAsStream("/assets/grauwolf/" + path)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException(path, e);
        }
    }
}
