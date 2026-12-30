package dev.luancher.mod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import party.iroiro.luajava.Lua;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Bounded, client-only reads. Never retain a server, player or chunk between calls. */
final class SnapshotReads {
    private SnapshotReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("worldSaveId", (sc, l) -> {
            if (absent()) return NIL;
            var server = mc().getSingleplayerServer();
            return server == null ? NIL : of(saveId(server.getWorldPath(LevelResource.ROOT)));
        });
        n.put("areaHeights", (sc, l) -> {
            if (absent()) return NIL;
            int x = WorldData.coordinate(l.toNumber(1)), z = WorldData.coordinate(l.toNumber(2));
            return of(area(x, z, integer(l, 3, 1, 32), integer(l, 4, 1, 32), (px, pz) -> WorldData.chunk(mc().level, px, pz)));
        });
        n.put("equipmentIndex", (sc, l) -> {
            if (absent()) return NIL;
            var player = mc().player;
            // Keep the cursor aligned with entityIndex, including non-living and hidden entries.
            var result = page(l, 128, mc().level.entitiesForRendering().iterator(), entity -> {
                if (!(entity instanceof LivingEntity living) || living.isRemoved() || living.isInvisibleTo(player))
                    return null;
                var row = new LinkedHashMap<>(entityRow(living.getId(), living.getUUID().toString(),
                    BuiltInRegistries.ENTITY_TYPE.getKey(living.getType()).toString()));
                var equipment = new LinkedHashMap<String, Object>();
                for (var slot : EquipmentSlot.values()) {
                    var item = living.getItemBySlot(slot);
                    if (!item.isEmpty()) equipment.put(slot.getName(), stack(item));
                }
                row.put("Equipment", equipment);
                return row;
            });
            ((List<?>) result[0]).removeIf(Objects::isNull);
            return result;
        });
        n.put("activeCooldowns", (sc, l) -> absent() ? NIL : cooldowns(l, mc().player.getCooldowns()));
        n.put("tickRate", (sc, l) -> absent() ? NIL : of(mc().level.tickRateManager().tickrate()));
    }

    // Integrated saves are siblings in this instance. Never expose an absolute filesystem path to Lua.
    static String saveId(Path root) {
        String directory = root.normalize().getFileName().toString();
        return UUID.nameUUIDFromBytes(directory.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static List<Map<String, Object>> area(int x, int z, int width, int depth,
                                           BiFunction<Integer, Integer, LevelChunk> lookup) {
        if (width < 1 || width > 32 || depth < 1 || depth > 32)
            throw new IllegalArgumentException("Expected a height area from 1 by 1 to 32 by 32");
        WorldData.coordinate(x);
        WorldData.coordinate(z);
        WorldData.coordinate((double) x + width - 1);
        WorldData.coordinate((double) z + depth - 1);
        var rows = new ArrayList<Map<String, Object>>(width * depth);
        // A 32 by 32 rectangle intersects at most nine chunks. Cache misses as well as hits.
        LevelChunk[][] chunks = new LevelChunk[3][3];
        for (int dz = 0; dz < depth; dz++) {
            for (int dx = 0; dx < width; dx++) {
                int px = x + dx, pz = z + dz;
                int cx = (px >> 4) - (x >> 4), cz = (pz >> 4) - (z >> 4);
                if ((dx == 0 || (px & 15) == 0) && (dz == 0 || (pz & 15) == 0))
                    chunks[cz][cx] = lookup.apply(px, pz);
                var chunk = chunks[cz][cx];
                var row = new LinkedHashMap<String, Object>();
                row.put("X", px);
                row.put("Z", pz);
                row.put("Loaded", chunk != null);
                if (chunk != null) {
                    height(row, chunk, Heightmap.Types.WORLD_SURFACE, "SurfaceY", px, pz);
                    height(row, chunk, Heightmap.Types.MOTION_BLOCKING, "MotionY", px, pz);
                    height(row, chunk, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, "MotionNoLeavesY", px, pz);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static void height(Map<String, Object> row, LevelChunk chunk, Heightmap.Types type, String key, int x, int z) {
        if (!chunk.hasPrimedHeightmap(type)) return;
        int value = chunk.getHeight(type, x & 15, z & 15);
        if (value >= chunk.getMinY()) row.put(key, value);
    }

    static Object[] cooldowns(Lua l, ItemCooldowns source) {
        var entries = (Map<?, ?>) field(ItemCooldowns.class, source, "cooldowns");
        int now = (int) field(ItemCooldowns.class, source, "tickCount");
        var result = page(l, 256, entries.entrySet().iterator(), entry -> {
            Object value = entry.getValue();
            return cooldown(entry.getKey().toString(), now, (int) field(value.getClass(), value, "startTime"),
                (int) field(value.getClass(), value, "endTime"));
        });
        ((List<?>) result[0]).removeIf(Objects::isNull);
        return result;
    }

    static Map<String, Object> cooldown(String group, int now, int start, int end) {
        int duration = end - start, remaining = end - now;
        if (duration <= 0 || remaining <= 0) return null;
        return Map.of("CooldownGroup", group, "RemainingTicks", remaining, "DurationTicks", duration,
            "Fraction", Math.min(1.0, (double) remaining / duration));
    }
}
