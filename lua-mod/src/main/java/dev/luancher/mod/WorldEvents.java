package dev.luancher.mod;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientBlockEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static dev.luancher.mod.LuaApi.*;

/** Client-only subscriptions. Fabric callbacks enqueue snapshots, never execute Lua or hold on to game objects. */
final class WorldEvents {
    private WorldEvents() {}

    private static final Map<String, Set<LuaScript>> LISTENERS = Map.of(
        "worldChunk", new HashSet<>(), "worldEntity", new HashSet<>(),
        "worldBlockEntity", new HashSet<>(), "worldLevel", new HashSet<>());
    private static final Map<LuaScript, Map<Integer, Watch>> WATCHES = new LinkedHashMap<>();
    private static int nextId = 1;

    static void init() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> ClientFeature.CHUNKS.run(() -> chunk(level, chunk, true)));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> ClientFeature.CHUNKS.run(() -> chunk(level, chunk, false)));
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> ClientFeature.ENTITIES.run(() -> entity(level, entity, true)));
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, level) -> ClientFeature.ENTITIES.run(() -> entity(level, entity, false)));
        ClientBlockEntityEvents.BLOCK_ENTITY_LOAD.register((entity, level) -> ClientFeature.BLOCK_ENTITIES.run(() -> blockEntity(level, entity, true)));
        ClientBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((entity, level) -> ClientFeature.BLOCK_ENTITIES.run(() -> blockEntity(level, entity, false)));
    }

    private static String dimension(ClientLevel level) {
        return level.dimension().identifier().toString();
    }

    private static void chunk(ClientLevel level, LevelChunk chunk, boolean loaded) {
        if (!loaded && mc().level == level) WorldEdits.forgetChunk(chunk.getPos().x(), chunk.getPos().z());
        if (LISTENERS.get("worldChunk").isEmpty()) return;
        var pos = chunk.getPos();
        send("worldChunk", Map.of("Dimension", dimension(level), "Loaded", loaded, "ChunkX", pos.x(), "ChunkZ", pos.z()));
    }

    private static void entity(ClientLevel level, Entity entity, boolean loaded) {
        if (!loaded && mc().level == level) {
            WorldEdits.unloaded(entity);
        }
        if (LISTENERS.get("worldEntity").isEmpty()) return;
        send("worldEntity", Map.of("Dimension", dimension(level), "Loaded", loaded,
            "Id", entity.getId(), "UUID", entity.getUUID().toString(),
            "Type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString(),
            "X", entity.getX(), "Y", entity.getY(), "Z", entity.getZ()));
    }

    private static void blockEntity(ClientLevel level, BlockEntity entity, boolean loaded) {
        if (LISTENERS.get("worldBlockEntity").isEmpty()) return;
        var pos = entity.getBlockPos();
        send("worldBlockEntity", Map.of("Dimension", dimension(level), "Loaded", loaded,
            "Type", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString(),
            "X", pos.getX(), "Y", pos.getY(), "Z", pos.getZ()));
    }

    static void levelChanged(ClientLevel level) {
        // Even a new level with the same dimension key invalidates the previous block snapshots.
        for (var entry : WATCHES.entrySet()) {
            entry.getValue().forEach((id, watch) -> watch.sample(entry.getKey(), id, null));
        }
        if (level != null && !LISTENERS.get("worldLevel").isEmpty()) send("worldLevel", Map.of("Dimension", dimension(level)));
    }

    private static void send(String event, Map<String, Object> snapshot) {
        for (LuaScript owner : LISTENERS.get(event)) owner.queue(event, snapshot);
    }

    static void listen(LuaScript owner, String event, boolean enabled) {
        var listeners = LISTENERS.get(event);
        if (listeners == null) throw new IllegalArgumentException("Unknown world event");
        if (enabled) listeners.add(owner);
        else listeners.remove(owner);
    }

    private static final class Watch {
        final BlockPos pos;
        BlockState previous;
        String dimension;

        Watch(BlockPos pos, ClientLevel level) {
            this.pos = pos;
            previous = read(level);
            if (previous != null) dimension = dimension(level);
        }

        private BlockState read(ClientLevel level) {
            return WorldData.available(level, pos) ? level.getBlockState(pos) : null;
        }

        private Map<String, Object> snapshot() {
            if (previous == null) return null;
            var properties = new LinkedHashMap<String, String>();
            previous.getValues().forEach(v -> properties.put(v.property().getName(), v.valueName()));
            return Map.of("Dimension", dimension, "X", pos.getX(), "Y", pos.getY(), "Z", pos.getZ(),
                "Id", BuiltInRegistries.BLOCK.getKey(previous.getBlock()).toString(), "State", properties);
        }

        void sample(LuaScript owner, int id, ClientLevel level) {
            BlockState current = read(level);
            if (previous == current) return; // block states are immutable and canonical
            var before = snapshot();
            previous = current;
            dimension = current == null ? null : dimension(level);
            owner.queue("blockwatch", id, before, snapshot());
        }
    }

    static int watch(LuaScript owner, BlockPos pos, ClientLevel level) {
        var group = WATCHES.computeIfAbsent(owner, k -> new LinkedHashMap<>());
        if (group.size() >= 64) throw new IllegalArgumentException("Already watching 64 blocks. Disconnect a watch first");
        int id = nextId++;
        group.put(id, new Watch(pos, level));
        return id;
    }

    static void unwatch(LuaScript owner, int id) {
        var group = WATCHES.get(owner);
        if (group == null) return;
        group.remove(id);
        if (group.isEmpty()) WATCHES.remove(owner);
    }

    static void tick(ClientLevel level) {
        if (WATCHES.isEmpty()) return;
        WATCHES.forEach((owner, group) -> group.forEach((id, watch) -> watch.sample(owner, id, level)));
    }

    static void release(LuaScript owner) {
        WATCHES.remove(owner);
        for (var group : LISTENERS.values()) group.remove(owner);
    }

    static void register(Map<String, LuaApi.Native> n) {
        // worldListen(event, enabled) sets delivery of one world event for this execution. Returns nothing.
        n.put("worldListen", (sc, l) -> {
            if (!l.isBoolean(2)) throw new IllegalArgumentException("Expected a boolean for worldListen");
            listen(sc, str(l, 1), l.toBoolean(2));
            return NONE;
        });
        // blockWatch(x, y, z) returns an ID for blockwatch(id, before, after), sampled once per client tick.
        n.put("blockWatch", (sc, l) -> of(watch(sc, WorldData.position(l), mc().level)));
        // blockUnwatch(id) removes one owned watch. Repeated calls are safe and return nothing.
        n.put("blockUnwatch", (sc, l) -> {
            unwatch(sc, (int) l.toNumber(1));
            return NONE;
        });
    }
}
