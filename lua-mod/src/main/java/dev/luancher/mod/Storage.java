package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** StorageService: small per-script key/value store in config/luancher-storage/<script>.json. */
final class Storage {
    private Storage() {}

    private static final Map<String, Map<String, String>> CACHE = new HashMap<>();
    private static final int MAX_BYTES = 1024 * 1024;

    private static Path file(String script) {
        String safe = script.replaceAll("[^A-Za-z0-9_.-]", "_");
        return FabricLoader.getInstance().getConfigDir().resolve("luancher-storage").resolve(safe + ".json");
    }

    private static Map<String, String> load(String script) {
        return CACHE.computeIfAbsent(script, s -> {
            try {
                Path f = file(s);
                if (Files.exists(f)) {
                    Map<String, String> m = new Gson().fromJson(Files.readString(f, StandardCharsets.UTF_8),
                        new TypeToken<LinkedHashMap<String, String>>() {}.getType());
                    if (m != null) return m;
                }
            } catch (Exception e) {
                LuaLog.warn(s, "Could not load the saved data: " + e.getMessage());
            }
            return new LinkedHashMap<>();
        });
    }

    static String get(String script, String key) { return load(script).get(key); }

    static List<String> keys(String script) { return new ArrayList<>(load(script).keySet()); }

    static void set(String script, String key, String value) {
        Map<String, String> m = load(script);
        if (value == null) m.remove(key); else m.put(key, value);
        String json = new Gson().toJson(m);
        if (json.length() > MAX_BYTES) {
            m.remove(key);
            throw new IllegalStateException("Too much data (limit 1 MB per script)");
        }
        try {
            Files.createDirectories(file(script).getParent());
            Files.writeString(file(script), json, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save: " + e.getMessage());
        }
    }
}
