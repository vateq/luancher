package dev.luancher.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Rotations;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.PacketEdits.blockState;
import static dev.luancher.mod.PacketEdits.coordinate;
import static dev.luancher.mod.PacketEdits.fromLua;
import static dev.luancher.mod.PacketEdits.integer;
import static dev.luancher.mod.PacketEdits.item;

/** Apply changes by entity metadata ID, preserving the captured serializer and entry order. */
final class PacketMetadata {
    private PacketMetadata() {}

    private static float axis(Map<?, ?> axes, String key) {
        float value = (float) coordinate(axes, key);
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Transform component out of range: " + key);
        return value;
    }

    private static Object transform(Object old, Object input) {
        boolean rotation = old instanceof Quaternionfc;
        if (!(input instanceof Map<?, ?> axes) || axes.size() != (rotation ? 4 : 3))
            throw new IllegalArgumentException(rotation ? "Expected quaternion {X,Y,Z,W}" : "Expected vector {X,Y,Z}");
        float x = axis(axes, "X"), y = axis(axes, "Y"), z = axis(axes, "Z");
        if (!rotation) return new Vector3f(x, y, z);
        var q = new Quaternionf(x, y, z, axis(axes, "W"));
        if (Math.abs(q.lengthSquared() - 1f) > 0.001f)
            throw new IllegalArgumentException("Expected a unit quaternion");
        return q;
    }

    // An empty Optional has no runtime element type. Only the captured serializer knows it.
    private static Optional<?> optionalMetadata(DataValue<?> entry, Optional<?> old, Object input) {
        Object serializer = entry.serializer();
        Class<?> type;
        if (serializer == EntityDataSerializers.OPTIONAL_COMPONENT) type = Component.class;
        else if (serializer == EntityDataSerializers.OPTIONAL_BLOCK_POS) type = BlockPos.class;
        else if (serializer == EntityDataSerializers.OPTIONAL_GLOBAL_POS) type = GlobalPos.class;
        else if (serializer == EntityDataSerializers.OPTIONAL_LIVING_ENTITY_REFERENCE) type = EntityReference.class;
        else if (serializer == EntityDataSerializers.OPTIONAL_BLOCK_STATE) type = BlockState.class;
        else throw new IllegalArgumentException("Unsupported optional metadata at id " + entry.id());
        if (input instanceof Map<?, ?> m && m.containsKey("Present")) {
            if (m.size() != 1 || !Boolean.FALSE.equals(m.get("Present")))
                throw new IllegalArgumentException("Use {Present=false} alone to clear optional metadata");
            return Optional.empty();
        }
        if (type == BlockState.class && !(input instanceof String))
            throw new IllegalArgumentException("Expected a block state string");
        if (type == EntityReference.class && !(input instanceof String))
            throw new IllegalArgumentException("Expected an entity UUID");
        if (type == Component.class && !(input instanceof String || input instanceof Map<?, ?>))
            throw new IllegalArgumentException("Expected text or {Json = '...'}");
        Object next = fromLua(input, type, old.orElse(null));
        if (next instanceof GlobalPos pos && !pos.dimension().isFor(net.minecraft.core.registries.Registries.DIMENSION))
            throw new IllegalArgumentException("Expected a minecraft:dimension key");
        if (next instanceof BlockState state && Block.getId(state) == 0)
            throw new IllegalArgumentException("Air encodes absence. Use {Present=false} to clear optional block state");
        return Optional.of(next);
    }

    private static Object typedMetadata(DataValue<?> entry, Object input) {
        Object old = entry.value();
        if (old instanceof Optional<?> opt) return optionalMetadata(entry, opt, input);
        if (old instanceof ItemStack) {
            if (!(input instanceof String || input instanceof Map<?, ?>))
                throw new IllegalArgumentException("Expected item id, stack fields or 'empty'");
            return item(input, old);
        }
        if (old instanceof Rotations) {
            if (!(input instanceof Map<?, ?> axes) || axes.size() != 3)
                throw new IllegalArgumentException("Expected rotations {X,Y,Z}");
            return new Rotations(axis(axes, "X"), axis(axes, "Y"), axis(axes, "Z"));
        }
        if (old instanceof BlockState && input instanceof String text) return blockState(text);
        if (old instanceof Holder<?> holder && input instanceof String && holder.unwrapKey().isPresent())
            return fromLua(input, Holder.class, old);
        if (entry.serializer() == EntityDataSerializers.PARTICLES && input instanceof List<?> list) {
            if (list.size() > 4096) throw new IllegalArgumentException("Expected at most 4096 particles");
            return list.stream().map(v -> metadataJson(v, ParticleOptions.class)).toList();
        }
        if (old instanceof ParticleOptions) return metadataJson(input, ParticleOptions.class);
        if (old instanceof VillagerData) return metadataJson(input, VillagerData.class);
        if (old instanceof ResolvableProfile) return metadataJson(input, ResolvableProfile.class);
        throw new IllegalArgumentException("Unsupported metadata value at id " + entry.id());
    }

    private static Object metadataJson(Object input, Class<?> type) {
        if (!(input instanceof Map<?, ?> m && m.get("Json") instanceof String))
            throw new IllegalArgumentException("Expected {Json = '...'} for " + type.getSimpleName());
        return fromLua(input, type, null);
    }

    // Keep the captured serializer, id, order and all untouched entries. A metadata id is not a list index.
    @SuppressWarnings("unchecked")
    private static <T> DataValue<T> replaceMetadata(DataValue<T> entry, Object input) {
        T old = entry.value();
        if (old instanceof Vector3fc || old instanceof Quaternionfc)
            return new DataValue<>(entry.id(), entry.serializer(), (T) transform(old, input));
        // OPTIONAL_UNSIGNED_INT encodes absence as zero and each nonnegative value as n + 1.
        // In particular -1 would silently erase a value, so the generic signed OptionalInt path is unsafe here.
        if (old instanceof OptionalInt) {
            OptionalInt next;
            if (input instanceof Map<?, ?> m && m.size() == 1 && Boolean.FALSE.equals(m.get("Present")))
                next = OptionalInt.empty();
            else if (input instanceof Number) next = OptionalInt.of((int) integer(input, 0, Integer.MAX_VALUE));
            else throw new IllegalArgumentException("Expected a nonnegative integer or {Present=false} at metadata id " + entry.id());
            return new DataValue<>(entry.id(), entry.serializer(), (T) next);
        }
        if (!(old instanceof Byte || old instanceof Integer || old instanceof Long || old instanceof Float
                || old instanceof Boolean || old instanceof String || old instanceof BlockPos || old instanceof Component
                || old instanceof Enum<?>))
            return new DataValue<>(entry.id(), entry.serializer(), (T) typedMetadata(entry, input));
        if (old instanceof String && (!(input instanceof String s) || s.length() > 32767))
            throw new IllegalArgumentException("Expected metadata text up to 32767 characters");
        Class<?> type = old instanceof Component ? Component.class
            : old instanceof Enum<?> e ? e.getDeclaringClass() : old.getClass();
        T value = (T) fromLua(input, type, old);
        return new DataValue<>(entry.id(), entry.serializer(), value);
    }

    static List<DataValue<?>> patchMetadata(Object old, Map<?, ?> changes) {
        if (!(old instanceof List<?> original)) throw new IllegalArgumentException("Patch needs a captured entity data packet");
        if (changes.size() != 1 || !(changes.get("Patch") instanceof List<?> patch) || patch.isEmpty() || patch.size() > 255)
            throw new IllegalArgumentException("Expected Patch = {{id = number, value = ...}, ...}");
        Map<Integer, Object> values = new HashMap<>();
        for (Object change : patch) {
            if (!(change instanceof Map<?, ?> row) || row.size() != 2 || row.get("value") == null)
                throw new IllegalArgumentException("Each metadata change needs id and value");
            int id = (int) integer(row.get("id"), 0, 254);
            if (values.put(id, row.get("value")) != null) throw new IllegalArgumentException("Duplicate metadata id " + id);
        }
        List<DataValue<?>> result = new ArrayList<>(original.size());
        for (Object item : original) {
            DataValue<?> entry = (DataValue<?>) item;
            Object input = values.remove(entry.id());
            result.add(input == null ? entry : replaceMetadata(entry, input));
        }
        if (!values.isEmpty()) throw new IllegalArgumentException("Missing metadata ids " + values.keySet());
        return result;
    }
}
