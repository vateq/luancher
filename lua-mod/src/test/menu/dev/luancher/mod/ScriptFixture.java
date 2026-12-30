package dev.luancher.mod;

import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** Isolated game directory for native Lua tests. No game provider, socket or launcher. */
final class ScriptFixture implements AutoCloseable {
    private final FabricLoader loader = FabricLoader.getInstance();
    private final Field gameDir = loader.getClass().getDeclaredField("gameDir");
    private final Object previous;
    private final Path root;

    ScriptFixture() throws Exception {
        gameDir.setAccessible(true);
        previous = gameDir.get(loader);
        root = Files.createTempDirectory(Path.of(".").toAbsolutePath().normalize(), "scripts-");
        Files.createDirectory(root.resolve("scripts"));
        Files.createDirectory(root.resolve("config"));
        Files.writeString(root.resolve("config/luancher-addons.json"), "{\"pycode\":true,\"scratchcode\":true}");
        gameDir.set(loader, root);
    }

    Path write(String name, String text) throws Exception {
        var path = root.resolve("scripts").resolve(name);
        Files.writeString(path, text);
        return path;
    }

    LuaScript execute(String name, String text) throws Exception {
        write(name, text);
        return ScriptManager.execute(name);
    }

    // Exercise the real bridge route without opening a listening socket.
    static Object route(String method, String path) throws Exception {
        var route = Bridge.class.getDeclaredMethod("route", String.class, String.class, String.class, JsonObject.class);
        route.setAccessible(true);
        return route.invoke(null, method, path, "", new JsonObject());
    }

    @Override public void close() throws Exception {
        try {
            Debugger.clearAll();
            ScriptManager.clear();
            try (var files = Files.walk(root)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) {
                    if (!file.startsWith(root)) throw new AssertionError("Unexpected path " + file);
                    Files.delete(file);
                }
            }
        } finally { gameDir.set(loader, previous); }
    }
}
