package dev.luancher.mod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Bounded, synchronous snapshots of the current level. No retained entities or chunk requests. */
final class AreaReads {
    private AreaReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("modifierIndex", (sc, l) -> absent() ? NIL : modifiers(l));
        n.put("chunkSections", (sc, l) -> absent() ? of(null, "no_world") : sections(
            integer(l, 1, -1875000, 1874999), integer(l, 2, -1875000, 1874999)));
        n.put("entityCollisions", (sc, l) -> absent() ? of(null, "no_world") : collisions(l));
    }

    private static Map<String,Object> identity(Entity entity) {
        return entityRow(entity.getId(), entity.getUUID().toString(),
            BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
    }

    static boolean appendModifiers(List<Object> out, String attribute, Iterable<AttributeModifier> values) {
        for (var value : values) {
            if (out.size() == 64) return false;
            out.add(Map.of("Attribute", attribute, "Id", value.id().toString(),
                "Amount", value.amount(), "Operation", value.operation().name()));
        }
        return true;
    }

    private static Object[] modifiers(Lua l) {
        var player = mc().player;
        var result = page(l, 32, mc().level.entitiesForRendering().iterator(), entity -> {
            if (!(entity instanceof LivingEntity living) || living.isRemoved() || living.isInvisibleTo(player))
                return null;
            var row = new LinkedHashMap<>(identity(living));
            var out = new ArrayList<Object>();
            int inspected = 0;
            // Do not call getInstance here. It adds default instances to the entity's attribute map.
            for (var attribute : living.getAttributes().getSyncableAttributes()) {
                var key = attribute.getAttribute().unwrapKey();
                if (++inspected > 1024 || key.isEmpty()
                    || !appendModifiers(out, key.get().identifier().toString(), attribute.getModifiers())) {
                    row.put("Truncated", true);
                    break;
                }
            }
            row.put("Modifiers", out);
            return row;
        });
        ((List<?>) result[0]).removeIf(Objects::isNull);
        return result;
    }

    static Map<String,Object> section(int y, boolean empty, boolean fluid, boolean blocksTick,
                                      boolean fluidsTick, List<String> biomes) {
        return Map.of("SectionY", y, "MinY", y * 16, "MaxY", y * 16 + 15,
            "OnlyAir", empty, "HasFluid", fluid, "RandomBlockTicks", blocksTick,
            "RandomFluidTicks", fluidsTick, "Biomes", biomes);
    }

    private static Object[] sections(int x, int z) {
        var chunk = WorldData.chunk(mc().level, x << 4, z << 4);
        if (chunk == null) return of(null, "unloaded");
        var data = chunk.getSections();
        if (data.length > 256) return of(null, "section_limit");
        var rows = new ArrayList<Object>(data.length);
        for (int i = 0; i < data.length; i++) {
            var s = data[i];
            if (s == null) continue;
            // A section has 4 x 4 x 4 biome samples. Report distinct keys in deterministic order.
            var biomes = new TreeSet<String>();
            s.getBiomes().getAll(b -> b.unwrapKey().ifPresent(key -> biomes.add(key.identifier().toString())));
            rows.add(section(chunk.getSectionYFromSectionIndex(i), s.hasOnlyAir(), s.hasFluid(),
                s.isRandomlyTickingBlocks(), s.isRandomlyTickingFluids(), List.copyOf(biomes)));
        }
        return of(rows);
    }

    static Map<String,Object> collision(Map<String,Object> identity, AABB box) {
        var row = new LinkedHashMap<>(identity);
        row.put("MinX", box.minX);
        row.put("MinY", box.minY);
        row.put("MinZ", box.minZ);
        row.put("MaxX", box.maxX);
        row.put("MaxY", box.maxY);
        row.put("MaxZ", box.maxZ);
        return row;
    }

    private static Object[] collisions(Lua l) {
        var level = mc().level;
        for (int i = 1; i <= 6; i++)
            if (!l.isNumber(i)) throw new IllegalArgumentException("Expected numeric minimum and maximum corners");
        var box = WorldData.area(l.toNumber(1), l.toNumber(2), l.toNumber(3),
            l.toNumber(4), l.toNumber(5), l.toNumber(6));
        Entity mover = l.isNoneOrNil(7) ? mc().player : level.getEntity(integer(l, 7, Integer.MIN_VALUE, Integer.MAX_VALUE));
        if (mover == null || mover.isRemoved()) return of(null, "unavailable");
        int lastX = WorldData.coordinate(Math.nextDown(box.maxX)) >> 4;
        int lastZ = WorldData.coordinate(Math.nextDown(box.maxZ)) >> 4;
        for (int x = WorldData.coordinate(box.minX) >> 4; x <= lastX; x++)
            for (int z = WorldData.coordinate(box.minZ) >> 4; z <= lastZ; z++)
                if (WorldData.chunk(level, x << 4, z << 4) == null) return of(null, "unloaded");
        // Match EntityGetter's collision filter and tolerance but retain identities and cap the result.
        var entities = new ArrayList<Entity>();
        if (box.getSize() >= 1e-7)
            level.getEntities(EntityTypeTest.forClass(Entity.class), box.inflate(1e-7),
                e -> e != mover && !e.isSpectator() && mover.canCollideWith(e), entities, 129);
        if (entities.size() > 128) return of(null, "collision_limit");
        return of(entities.stream().map(e -> collision(identity(e), e.getBoundingBox())).toList());
    }
}
