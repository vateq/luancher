package dev.luancher.mod;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SwarmService: messages between all games started from this Luancher (all instances, also several at once).
 * Each message is a small file in a shared folder next to the instances; every game reads the new ones.
 */
final class Swarm {
    private Swarm() {}

    static final String ME = UUID.randomUUID().toString().substring(0, 8);
    private static final long TTL_MS = 30_000;
    private static final Map<String, Long> SEEN = new HashMap<>();
    private static final long STARTED = System.currentTimeMillis();
    private static int ticks;

    static Path dir() {
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath();
        Path instances = game.getParent();
        return (instances != null ? instances : game).resolve(".swarm");
    }

    static String name() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getUser() != null ? mc.getUser().getName() : "?";
    }

    static void send(String channel, String text) throws java.io.IOException {
        Path d = dir();
        Files.createDirectories(d);
        long now = System.currentTimeMillis();
        String file = now + "-" + ME + "-" + UUID.randomUUID().toString().substring(0, 6) + ".msg";
        Path tmp = d.resolve(file + ".tmp");
        Files.writeString(tmp, channel + "\n" + name() + "\n" + text, StandardCharsets.UTF_8);
        Files.move(tmp, d.resolve(file));
        SEEN.put(file, now);
    }

    /** Every 5 ticks: new messages from other games go to scripts as the "swarm" event; files older than 30 s are deleted. */
    static void tick() {
        if (++ticks % 5 != 0) return;
        poll(dir(), System.currentTimeMillis());
    }

    static void poll(Path d, long now) {
        // A different instance may already have removed the file or the entire directory.
        long cutoff = now - TTL_MS;
        SEEN.values().removeIf(sent -> sent < cutoff || sent > now);
        if (!Files.isDirectory(d)) return;
        try (var files = Files.list(d)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String n = f.getFileName().toString();
                if (!n.endsWith(".msg")) continue;
                int dash = n.indexOf('-');
                long t;
                try { t = Long.parseLong(n.substring(0, dash)); } catch (Exception e) { continue; }
                if (t < cutoff) { try { Files.deleteIfExists(f); } catch (Exception ignored) {} continue; }
                if (t > now || t < STARTED - 1000 || SEEN.putIfAbsent(n, t) != null) continue;
                if (n.contains("-" + ME + "-")) continue;
                String[] parts = Files.readString(f, StandardCharsets.UTF_8).split("\n", 3);
                if (parts.length < 3) continue;
                ScriptManager.broadcast("swarm", parts[0], parts[2], parts[1]);
            }
        } catch (Exception ignored) {
        }
    }

    static void register(Map<String, LuaApi.Native> n) {
        // swarmSend(channel, text): to every other game started from this Luancher.
        n.put("swarmSend", (sc, l) -> {
            try { send(LuaApi.str(l, 1), LuaApi.str(l, 2)); } catch (java.io.IOException e) { throw new IllegalStateException("Swarm: " + e.getMessage()); }
            return LuaApi.NONE;
        });
        n.put("swarmId", (sc, l) -> LuaApi.of(ME));
    }
}
