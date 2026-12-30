package dev.luancher.mod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.storage.LevelData;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Client replicas only. These reads neither query the integrated server nor load terrain. */
final class LivingReads {
    private LivingReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("attributeIndex", (sc, l) -> absent() ? NIL : index(l, true));
        n.put("effectIndex", (sc, l) -> absent() ? NIL : index(l, false));
        n.put("respawnPoint", (sc, l) -> absent() ? NIL : respawn(mc().level.getRespawnData()));
        n.put("lastDamageSource", (sc, l) -> {
            if (absent()) return NIL;
            var target = mc().level.getEntity(integer(l, 1, Integer.MIN_VALUE, Integer.MAX_VALUE));
            if (!(target instanceof LivingEntity living) || living.isRemoved()) return NIL;
            var source = living.getLastDamageSource(integer(l, 2, 0, 1200));
            if (source == null) return NIL;
            var row = new LinkedHashMap<String,Object>();
            row.put("Source", "Client");
            row.put("EntityId", living.getId());
            source.typeHolder().unwrapKey().ifPresent(key -> row.put("DamageType", key.identifier().toString()));
            if (source.getEntity() != null) row.put("CauseId", source.getEntity().getId());
            if (source.getDirectEntity() != null) row.put("DirectId", source.getDirectEntity().getId());
            // A projectile's current coordinates are not necessarily the position supplied with the damage.
            var pos = source.sourcePositionRaw();
            if (pos != null) row.put("Position", EntityData.vec(pos.x, pos.y, pos.z));
            return of(row);
        });
        n.put("tickState", (sc, l) -> absent() ? NIL : of(ticks(mc().level.tickRateManager())));
    }

    private static Object[] index(Lua l, boolean attributes) {
        var player = mc().player;
        // Count all scanned entries, just like GetEntityIndex and GetEquipmentIndex.
        var result = page(l, 32, mc().level.entitiesForRendering().iterator(), entity -> {
            if (!(entity instanceof LivingEntity living) || living.isRemoved() || living.isInvisibleTo(player))
                return null;
            var row = new LinkedHashMap<>(entityRow(living.getId(), living.getUUID().toString(),
                BuiltInRegistries.ENTITY_TYPE.getKey(living.getType()).toString()));
            if (attributes) {
                var values = living.getAttributes();
                var out = new LinkedHashMap<String,Object>();
                int inspected = 0;
                for (var holder : BuiltInRegistries.ATTRIBUTE.asHolderIdMap()) {
                    if (++inspected > 1024) { row.put("Truncated", true); break; }
                    if (!holder.value().isClientSyncable() || !values.hasAttribute(holder)) continue;
                    if (out.size() == 64) { row.put("Truncated", true); break; }
                    // getInstance would materialize default values in the living entity.
                    out.put(BuiltInRegistries.ATTRIBUTE.getKey(holder.value()).toString(),
                        Map.of("Base", values.getBaseValue(holder), "Value", values.getValue(holder)));
                }
                row.put("Attributes", out);
            } else {
                var out = new ArrayList<Object>();
                for (var effect : living.getActiveEffects()) {
                    if (out.size() == 64) { row.put("Truncated", true); break; }
                    out.add(NetApi.effectMap(effect));
                }
                row.put("Effects", out);
            }
            return row;
        });
        ((List<?>) result[0]).removeIf(Objects::isNull);
        return result;
    }

    static Object[] respawn(LevelData.RespawnData data) {
        if (data == null) return NIL;
        var pos = data.pos();
        return of(Map.of("Dimension", data.dimension().identifier().toString(),
            "X", pos.getX(), "Y", pos.getY(), "Z", pos.getZ(), "Yaw", data.yaw(), "Pitch", data.pitch()));
    }

    static Map<String,Object> ticks(TickRateManager manager) {
        return Map.of("TickRate", manager.tickrate(), "Frozen", manager.isFrozen(),
            "RunsNormally", manager.runsNormally(), "StepsRemaining", manager.frozenTicksToRun());
    }
}
