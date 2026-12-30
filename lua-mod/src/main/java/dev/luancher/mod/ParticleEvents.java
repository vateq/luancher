package dev.luancher.mod;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static dev.luancher.mod.LuaApi.*;

/** Samples creation requests that produced a local particle, including effects not sent over the network. */
public final class ParticleEvents {
    private ParticleEvents() {}

    /** A build without the optional hook must report the missing capability when subscribing. */
    public interface Installed {}

    private static final Map<LuaScript, Batch> LISTENERS = new HashMap<>();
    private static volatile boolean active;

    private static final class Batch {
        ArrayList<Map<String, Object>> pending;
        long skipped;

        void flush(LuaScript owner) {
            if (pending == null) return;
            owner.queue("localparticles", pending, skipped);
            pending = null;
            skipped = 0;
        }
    }

    static void register(Map<String, LuaApi.Native> n) {
        // particleListen(enabled) toggles batches of at most 128 local spawns per tick, with an overflow count.
        n.put("particleListen", (sc, l) -> {
            if (!l.isBoolean(1)) throw new IllegalArgumentException("Expected a boolean");
            if (l.toBoolean(1) && !(mc().particleEngine instanceof Installed))
                throw new IllegalStateException("Local particle observation needs the ParticleEngineMixin hook");
            listen(sc, l.toBoolean(1));
            return NONE;
        });
    }

    static void listen(LuaScript owner, boolean enable) {
        if (enable) LISTENERS.computeIfAbsent(owner, s -> new Batch());
        else LISTENERS.remove(owner);
        active = !LISTENERS.isEmpty();
    }

    public static boolean active() { return active; }

    public static void onSpawn(ParticleOptions options, double x, double y, double z, double dx, double dy, double dz) {
        if (!mc().isSameThread()) return;
        enqueue(BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType()), x, y, z, dx, dy, dz);
    }

    static void enqueue(net.minecraft.resources.Identifier type, double x, double y, double z, double dx, double dy, double dz) {
        Map<String, Object> data = null;
        for (var batch : LISTENERS.values()) {
            if (batch.pending == null) batch.pending = new ArrayList<>();
            if (batch.pending.size() >= 128) {
                batch.skipped++;
                continue;
            }
            if (data == null) data = Map.of("Id", String.valueOf(type),
                "X", x, "Y", y, "Z", z, "DX", dx, "DY", dy, "DZ", dz);
            batch.pending.add(data);
        }
    }

    static void levelChanged() {
        // Keep subscriptions but never deliver an old world's pending positions in a new one.
        for (var batch : LISTENERS.values()) {
            batch.pending = null;
            batch.skipped = 0;
        }
    }

    static void tick() {
        if (active) LISTENERS.forEach((script, batch) -> batch.flush(script));
    }
}
