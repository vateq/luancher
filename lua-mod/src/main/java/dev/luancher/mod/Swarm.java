package dev.luancher.mod;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SwarmService: messages between all games started from this Luancher (all instances, also several at once).
 * Each message is a small file in a shared folder next to the instances; every game reads the new ones.
 */
final class Swarm {
    private Swarm() {}

    static final String ME = UUID.randomUUID().toString().substring(0, 8);
    private static final Set<String> SEEN = new HashSet<>();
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
        String file = System.currentTimeMillis() + "-" + ME + "-" + UUID.randomUUID().toString().substring(0, 6) + ".msg";
        Path tmp = d.resolve(file + ".tmp");
        Files.writeString(tmp, channel + "\n" + name() + "\n" + text, StandardCharsets.UTF_8);
        Files.move(tmp, d.resolve(file));
        SEEN.add(file);
    }

    /** Every 5 ticks: new messages from other games go to scripts as the "swarm" event; files older than 30 s are deleted. */
    static void tick() {
        if (++ticks % 5 != 0) return;
        Path d = dir();
        if (!Files.isDirectory(d)) return;
        long now = System.currentTimeMillis();
        try (var files = Files.list(d)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String n = f.getFileName().toString();
                if (!n.endsWith(".msg")) continue;
                int dash = n.indexOf('-');
                long t;
                try { t = Long.parseLong(n.substring(0, dash)); } catch (Exception e) { continue; }
                if (now - t > 30_000) { try { Files.deleteIfExists(f); } catch (Exception ignored) {} SEEN.remove(n); continue; }
                if (t < STARTED - 1000 || SEEN.contains(n)) continue;
                SEEN.add(n);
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
