package dev.luancher.mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Addons turned on in the launcher (Addons tab), stored per instance in config/luancher-addons.json,
 * e.g. {"scratchcode": true, "pycode": true}. Read again when it changes, so turning one on needs no restart.
 */
public final class Addons {
    private Addons() {}

    private static long stamp = Long.MIN_VALUE;
    private static JsonObject state = new JsonObject();

    static Path file() { return FabricLoader.getInstance().getGameDir().resolve("config").resolve("luancher-addons.json"); }

    public static synchronized boolean enabled(String id) {
        Path f = file();
        long m;
        try { m = Files.exists(f) ? Files.getLastModifiedTime(f).toMillis() : -1; } catch (Exception e) { m = -1; }
        if (m != stamp) {
            stamp = m;
            state = new JsonObject();
            if (m >= 0) {
                try {
                    JsonElement el = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
                    if (el.isJsonObject()) state = el.getAsJsonObject();
                } catch (Exception e) {
                    LuaLog.warn("Luancher", "Could not read " + f.getFileName() + ": " + e.getMessage());
                }
            }
        }
        JsonElement v = state.get(id);
        return v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean() && v.getAsBoolean();
    }

    /** True for files the game can run: .lua always, .py when PyCode is on. */
    public static boolean runnable(String fileName) {
        String n = fileName.toLowerCase();
        return n.endsWith(".lua") || (n.endsWith(".py") && enabled("pycode"));
    }
}
