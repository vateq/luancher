package dev.luancher.mod;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.ResourceKeyArgument;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.commands.arguments.ResourceSelectorArgument;
import net.minecraft.commands.arguments.ScoreHolderArgument;
import net.minecraft.commands.arguments.TimeArgument;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.commands.synchronization.ArgumentTypeInfos;
import net.minecraft.commands.synchronization.brigadier.DoubleArgumentInfo;
import net.minecraft.commands.synchronization.brigadier.FloatArgumentInfo;
import net.minecraft.commands.synchronization.brigadier.IntegerArgumentInfo;
import net.minecraft.commands.synchronization.brigadier.LongArgumentInfo;
import net.minecraft.commands.synchronization.brigadier.StringArgumentSerializer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.PositionAndRotation;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.BundleDelimiterPacket;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.BundlerInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.VecDelta;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.PacketFields.NULLABLE;
import static dev.luancher.mod.PacketFields.View;
import static dev.luancher.mod.PacketFields.allFields;
import static dev.luancher.mod.PacketFields.argument;
import static dev.luancher.mod.PacketFields.fieldCodec;
import static dev.luancher.mod.PacketFields.fieldError;
import static dev.luancher.mod.PacketFields.fieldRegistries;
import static dev.luancher.mod.PacketFields.fieldRegistry;
import static dev.luancher.mod.PacketFields.fields;
import static dev.luancher.mod.PacketFields.raw;
import static dev.luancher.mod.PacketFields.requireRegistry;
import static dev.luancher.mod.PacketSpy.className;

/** Decode script fields using the declared type and rebuild packets without mutating the source. */
final class PacketEdits {
    private PacketEdits() {}

    private static double number(Object v) {
        if (v instanceof Number n && Double.isFinite(n.doubleValue())) return n.doubleValue();
        throw new IllegalArgumentException("Expected a finite number, got " + v);
    }

    static long integer(Object v, long min, long max) {
        long n;
        if (v instanceof String text) n = Long.parseLong(text);
        else {
            double d = number(v);
            if (d != Math.rint(d) || d >= 0x1p63 || d < -0x1p63) throw new IllegalArgumentException("Expected an integer, got " + v);
            n = (long) d;
        }
        if (n < min || n > max) throw new IllegalArgumentException("Expected " + min + ".." + max + ", got " + v);
        return n;
    }

    static ItemStack item(Object v, Object old) {
        if ("empty".equals(v)) return ItemStack.EMPTY;
        Map<?, ?> m = v instanceof Map<?, ?> map ? map : Map.of("Id", v);
        ItemStack stack = old instanceof ItemStack s ? s.copy() : ItemStack.EMPTY;
        if (m.get("Nbt") instanceof String nbt) {
            requireRegistry("item NBT");
            stack = NbtApi.decode(nbt);
        }
        Object id = m.containsKey("Id") ? m.get("Id") : m.get("id");
        if (id != null) {
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(id.toString()))
                .orElseThrow(() -> new IllegalArgumentException("Unknown item '" + id + "'"));
            if (stack.isEmpty() || !stack.is(item)) stack = new ItemStack(item);
        } else if (stack.isEmpty()) throw new IllegalArgumentException("ItemStack needs Id, Nbt or 'empty'");
        Object count = m.containsKey("Count") ? m.get("Count") : m.get("count");
        if (!stack.isEmpty() && count != null) stack.setCount((int) integer(count, 0, Integer.MAX_VALUE));
        if (m.get("Durability") != null && stack.isDamageableItem())
            stack.setDamageValue(stack.getMaxDamage() - (int) integer(m.get("Durability"), 0, stack.getMaxDamage()));
        return stack.isEmpty() ? ItemStack.EMPTY : stack;
    }

    private static double coordinate(Map<?, ?> m, String key, Object old) {
        if (old == null || m.containsKey(key) || m.containsKey(key.toLowerCase(Locale.ROOT))) return coordinate(m, key);
        for (Object name : m.keySet())
            if (!(name instanceof String axis) || axis.length() != 1 || !"xyzXYZ".contains(axis))
                throw new IllegalArgumentException("Unknown coordinate " + name);
        if (old instanceof Vec3 v) return key.equals("X") ? v.x : key.equals("Y") ? v.y : v.z;
        var pos = (BlockPos) old;
        return key.equals("X") ? pos.getX() : key.equals("Y") ? pos.getY() : pos.getZ();
    }

    static double coordinate(Map<?, ?> m, String key) {
        Object value = m.containsKey(key) ? m.get(key) : m.get(key.toLowerCase(Locale.ROOT));
        if (value == null) throw new IllegalArgumentException("Missing coordinate " + key + ". Expected Vector3 or {X, Y, Z}");
        return number(value);
    }

    static BlockState blockState(String text) {
        try {
            var reader = new com.mojang.brigadier.StringReader(text);
            var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, reader, false).blockState();
            if (reader.canRead()) throw new IllegalArgumentException("Unexpected text after block state");
            return state;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException("Invalid block state: " + e.getMessage(), e);
        }
    }

    // Brigadier templates are inner classes. Reflective copies lose the enclosing serializer.
    private static Object commandArgument(ArgumentTypeInfo.Template<?> template, Map<?, ?> input) {
        if (template instanceof TimeArgument.Info.Template) {
            if (input.size() != 1 || !input.containsKey("min")) throw new IllegalArgumentException("Expected time minimum");
            return ArgumentTypeInfos.unpack(TimeArgument.time((int) integer(input.get("min"), Integer.MIN_VALUE, Integer.MAX_VALUE)));
        }
        if (template instanceof ScoreHolderArgument.Info.Template) {
            if (input.size() != 1 || !(input.get("multiple") instanceof Boolean multiple))
                throw new IllegalArgumentException("Expected boolean multiple");
            return ArgumentTypeInfos.unpack(multiple ? ScoreHolderArgument.scoreHolders() : ScoreHolderArgument.scoreHolder());
        }
        if (input.containsKey("registryKey")) {
            if (input.size() != 1 || !(input.get("registryKey") instanceof String id))
                throw new IllegalArgumentException("Expected registryKey as a registry identifier");
            var previous = fields(template, 0, new View(true)).get("registryKey");
            if (!(previous instanceof String original)) throw new IllegalArgumentException("Not a registry argument");
            if (id.equals(original)) return template;
            int separator = id.indexOf('|');
            if (separator >= 0 && !id.substring(0, separator + 1).equals(original.substring(0, original.indexOf('|') + 1)))
                throw new IllegalArgumentException("Invalid registry key " + id);
            var key = ResourceKey.createRegistryKey(Identifier.parse(id.substring(separator + 1)));
            var access = fieldRegistries();
            access.lookupOrThrow(key);
            var info = template.type();
            if (info instanceof ResourceKeyArgument.Info<?>) return ArgumentTypeInfos.unpack(ResourceKeyArgument.key(key));
            if (info instanceof ResourceOrTagKeyArgument.Info<?>) return ArgumentTypeInfos.unpack(ResourceOrTagKeyArgument.resourceOrTagKey(key));
            var context = CommandBuildContext.simple(access, FeatureFlags.DEFAULT_FLAGS);
            if (info instanceof ResourceArgument.Info<?>) return ArgumentTypeInfos.unpack(ResourceArgument.resource(context, key));
            if (info instanceof ResourceOrTagArgument.Info<?>) return ArgumentTypeInfos.unpack(ResourceOrTagArgument.resourceOrTag(context, key));
            if (info instanceof ResourceSelectorArgument.Info<?>) return ArgumentTypeInfos.unpack(ResourceSelectorArgument.resourceSelector(context, key));
            throw new IllegalArgumentException("Unsupported registry argument");
        }
        if (template instanceof StringArgumentSerializer.Template) {
            if (input.size() != 1 || !input.containsKey("type"))
                throw new IllegalArgumentException("Expected string argument type");
            var type = (StringArgumentType.StringType) fromLua(input.get("type"), StringArgumentType.StringType.class, null);
            return ArgumentTypeInfos.unpack(switch (type) {
                case SINGLE_WORD -> StringArgumentType.word();
                case QUOTABLE_PHRASE -> StringArgumentType.string();
                case GREEDY_PHRASE -> StringArgumentType.greedyString();
            });
        }
        if (template instanceof EntityArgument.Info.Template) {
            var flags = fields(template, 0, new View(true));
            for (var entry : input.entrySet()) {
                if (!flags.containsKey(entry.getKey()) || !(entry.getValue() instanceof Boolean flag))
                    throw new IllegalArgumentException("Expected boolean single or playersOnly");
                flags.put(entry.getKey().toString(), flag);
            }
            boolean single = (boolean) flags.get("single"), players = (boolean) flags.get("playersOnly");
            return ArgumentTypeInfos.unpack(players ? single ? EntityArgument.player() : EntityArgument.players()
                : single ? EntityArgument.entity() : EntityArgument.entities());
        }
        for (Object key : input.keySet())
            if (!"min".equals(key) && !"max".equals(key)) throw new IllegalArgumentException("Unknown argument bound " + key);
        if (template instanceof IntegerArgumentInfo.Template t) {
            var old = t.instantiate(null);
            int min = input.containsKey("min") ? (int) integer(input.get("min"), Integer.MIN_VALUE, Integer.MAX_VALUE) : old.getMinimum();
            int max = input.containsKey("max") ? (int) integer(input.get("max"), Integer.MIN_VALUE, Integer.MAX_VALUE) : old.getMaximum();
            if (min <= max) return ArgumentTypeInfos.unpack(IntegerArgumentType.integer(min, max));
        } else if (template instanceof LongArgumentInfo.Template t) {
            var old = t.instantiate(null);
            long min = input.containsKey("min") ? integer(input.get("min"), Long.MIN_VALUE, Long.MAX_VALUE) : old.getMinimum();
            long max = input.containsKey("max") ? integer(input.get("max"), Long.MIN_VALUE, Long.MAX_VALUE) : old.getMaximum();
            if (min <= max) return ArgumentTypeInfos.unpack(LongArgumentType.longArg(min, max));
        } else if (template instanceof FloatArgumentInfo.Template t) {
            var old = t.instantiate(null);
            float min = input.containsKey("min") ? (float) fromLua(input.get("min"), float.class, null) : old.getMinimum();
            float max = input.containsKey("max") ? (float) fromLua(input.get("max"), float.class, null) : old.getMaximum();
            if (min <= max) return ArgumentTypeInfos.unpack(FloatArgumentType.floatArg(min, max));
        } else if (template instanceof DoubleArgumentInfo.Template t) {
            var old = t.instantiate(null);
            double min = input.containsKey("min") ? number(input.get("min")) : old.getMinimum();
            double max = input.containsKey("max") ? number(input.get("max")) : old.getMaximum();
            if (min <= max) return ArgumentTypeInfos.unpack(DoubleArgumentType.doubleArg(min, max));
        } else throw new IllegalArgumentException("Expected a numeric command argument");
        throw new IllegalArgumentException("Argument minimum exceeds maximum");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static Object fromLua(Object v, Type type, Object old) {
        Class<?> t = raw(type);
        if (t == Optional.class || t == OptionalInt.class) {
            boolean empty = v == null || v instanceof Map<?, ?> m && Boolean.FALSE.equals(m.get("Present"));
            if (t == OptionalInt.class) return empty ? OptionalInt.empty() : OptionalInt.of((int) integer(v, Integer.MIN_VALUE, Integer.MAX_VALUE));
            Object previous = old instanceof Optional<?> opt ? opt.orElse(null) : null;
            return empty ? Optional.empty() : Optional.of(fromLua(v, argument(type, 0), previous));
        }
        if (v == null) throw new IllegalArgumentException("Expected " + t.getSimpleName() + ", got nil");
        if (t == Object.class && old != null) t = old.getClass();
        if (t == int.class || t == Integer.class) return (int) integer(v, Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (t == long.class || t == Long.class) return integer(v, Long.MIN_VALUE, Long.MAX_VALUE);
        if (t == short.class || t == Short.class) return (short) integer(v, Short.MIN_VALUE, Short.MAX_VALUE);
        if (t == byte.class || t == Byte.class) return (byte) integer(v, Byte.MIN_VALUE, Byte.MAX_VALUE);
        if (t == double.class || t == Double.class) return number(v);
        if (t == float.class || t == Float.class) {
            float n = (float) number(v);
            if (!Float.isFinite(n)) throw new IllegalArgumentException("Number exceeds float range");
            return n;
        }
        if (t == boolean.class || t == Boolean.class) {
            if (v instanceof Boolean b) return b;
            if (v instanceof Number n) return number(n) != 0;
            throw new IllegalArgumentException("Expected true or false");
        }
        if (t == char.class || t == Character.class) {
            if (v instanceof String s && s.length() == 1) return s.charAt(0);
            throw new IllegalArgumentException("Expected one character");
        }
        if (t == String.class) return String.valueOf(v);
        if (t.isEnum()) {
            for (Object constant : t.getEnumConstants()) if (((Enum<?>) constant).name().equalsIgnoreCase(v.toString())) return constant;
            throw new IllegalArgumentException("Unknown " + t.getSimpleName() + " '" + v + "'. Expected " + java.util.Arrays.toString(t.getEnumConstants()));
        }
        if (t == CustomPacketPayload.class && v instanceof Map<?, ?> payload
                && (old == null || old instanceof BrandPayload)) {
            if (payload.containsKey("Channel") && !"minecraft:brand".equals(payload.get("Channel")))
                throw new IllegalArgumentException("Only minecraft:brand can be created from fields");
            for (var key : payload.keySet())
                if (!"brand".equals(key) && !"Channel".equals(key))
                    throw new IllegalArgumentException("Unknown minecraft:brand field " + key);
            if (old instanceof BrandPayload brand && !payload.containsKey("brand")) return brand;
            if (!(payload.get("brand") instanceof String text) || text.length() > 32767)
                throw new IllegalArgumentException("Expected brand text up to 32767 characters");
            return new BrandPayload(text);
        }
        if (t == BlockState.class && v instanceof String text) return blockState(text);
        if (t == EntityReference.class && v instanceof String text) return EntityReference.of(UUID.fromString(text));
        if (v instanceof String id) {
            Registry<?> registry = fieldRegistry(t);
            if (registry != null) return registry.getOptional(Identifier.parse(id))
                .orElseThrow(() -> new IllegalArgumentException("Unknown " + registry.key().identifier() + " '" + id + "'"));
        }
        if (old instanceof ArgumentTypeInfo.Template<?> template && v instanceof Map<?, ?> map)
            return commandArgument(template, map);
        if (v instanceof Map<?, ?> map && map.containsKey("Json")) {
            Codec<Object> codec = fieldCodec(t);
            if (codec != null) {
                if (map.size() != 1 || !(map.get("Json") instanceof String json) || json.length() > 262144)
                    throw new IllegalArgumentException("Expected {Json = '...'} up to 262144 characters");
                return codec.parse(fieldRegistries().createSerializationContext(JsonOps.INSTANCE), com.google.gson.JsonParser.parseString(json)).getOrThrow();
            }
        }
        if (t == UUID.class) return UUID.fromString(v.toString());
        if (t == Instant.class) return Instant.parse(v.toString());
        if (t == Identifier.class) return Identifier.parse(v.toString());
        if (t == ResourceKey.class || t == Holder.class) {
            // Exports carry the registry too. The separator cannot occur in a Minecraft identifier.
            String name = v.toString();
            int split = name.indexOf('|');
            ResourceKey<?> previous = old instanceof Holder<?> h ? h.unwrapKey().orElse(null)
                : old instanceof ResourceKey<?> key ? key : null;
            if (split < 0 && previous == null) throw new IllegalArgumentException("Expected 'registry|id' for " + t.getSimpleName());
            Identifier registry = split < 0 ? previous.registry() : Identifier.parse(name.substring(0, split));
            if (previous != null && !previous.registry().equals(registry))
                throw new IllegalArgumentException("Expected registry " + previous.registry());
            var registryKey = ResourceKey.createRegistryKey(registry);
            var key = ResourceKey.create(registryKey, Identifier.parse(name.substring(split + 1)));
            if (t == ResourceKey.class) return key;
            return fieldRegistries().lookupOrThrow(registryKey).getOrThrow(key);
        }
        if (Tag.class.isAssignableFrom(t) && (v instanceof String || v instanceof Map<?, ?> m && m.containsKey("Snbt"))) {
            Object text = v instanceof Map<?, ?> m ? m.get("Snbt") : v;
            if (!(text instanceof String snbt)) throw new IllegalArgumentException("Expected an SNBT string");
            try {
                Tag tag = TagParser.create(NbtOps.INSTANCE).parseFully(snbt);
                if (!t.isInstance(tag)) throw new IllegalArgumentException("Expected " + t.getSimpleName() + ", got " + tag.getClass().getSimpleName());
                return tag;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
                throw new IllegalArgumentException("Invalid SNBT: " + ex.getMessage(), ex);
            }
        }
        if (t == Component.class) {
            if (v instanceof Map<?, ?> m && m.get("Json") instanceof String json) {
                requireRegistry("styled text");
                var ops = Minecraft.getInstance().getConnection().registryAccess().createSerializationContext(JsonOps.INSTANCE);
                return ComponentSerialization.CODEC.parse(ops, com.google.gson.JsonParser.parseString(json)).getOrThrow();
            }
            if (v instanceof Map<?, ?>) throw new IllegalArgumentException("Expected text or {Json = '...'}");
            if (old instanceof Component c && c.getString().equals(v)) return c;
            return Component.literal(v.toString());
        }
        if (t == ItemStack.class) return item(v, old);
        if (t == Vec3.class || t == BlockPos.class) {
            if (!(v instanceof Map<?, ?> m)) throw new IllegalArgumentException("Expected Vector3 or {X, Y, Z}");
            // 0.6.0 allowed partial lower-case field edits through reflection. Keep the missing
            // axes from the original without writing through final fields or accepting a partial Create.
            double x = coordinate(m, "X", old), y = coordinate(m, "Y", old), z = coordinate(m, "Z", old);
            return t == Vec3.class ? new Vec3(x, y, z) : BlockPos.containing(x, y, z);
        }
        if (t == Vec3i.class || t == SectionPos.class) {
            if (!(v instanceof Map<?, ?> m)) throw new IllegalArgumentException("Expected integer coordinates");
            var xyz = new LinkedHashMap<Object, Object>();
            if (old instanceof Vec3i previous) {
                xyz.put("x", previous.getX());
                xyz.put("y", previous.getY());
                xyz.put("z", previous.getZ());
            }
            for (var entry : m.entrySet()) {
                String key = entry.getKey().toString().toLowerCase(Locale.ROOT);
                if (!Set.of("x", "y", "z").contains(key)) throw new IllegalArgumentException("Unknown coordinate " + key);
                xyz.put(key, entry.getValue());
            }
            int x = (int) integer(coordinate(xyz, "X"), Integer.MIN_VALUE, Integer.MAX_VALUE);
            int y = (int) integer(coordinate(xyz, "Y"), Integer.MIN_VALUE, Integer.MAX_VALUE);
            int z = (int) integer(coordinate(xyz, "Z"), Integer.MIN_VALUE, Integer.MAX_VALUE);
            return t == SectionPos.class ? SectionPos.of(x, y, z) : new Vec3i(x, y, z);
        }
        if (v instanceof Map<?, ?> m && t == BlockHitResult.class)
            return rebuild(old, t, (Map<String, Object>) m);
        if (v instanceof Map<?, ?> m && t == PositionAndRotation.class)
            return rebuild(old instanceof PositionAndRotation pos ? pos.immutable() : null,
                PositionAndRotation.Immutable.class, (Map<String, Object>) m);
        if (v instanceof Map<?, ?> m && t == PositionPath.class && old == null && !m.containsKey("steps"))
            return rebuild(null, PositionPath.Linear.class, (Map<String, Object>) m);
        if (t == VecDelta.class && v instanceof Map<?, ?> m) {
            // 26.3 encodes linear and stepped deltas differently. An empty step list would be
            // decoded as a linear delta and make the reader consume bytes that were never written.
            Class<?> kind = m.containsKey("steps") ? VecDelta.Stepped.class : VecDelta.Linear.class;
            VecDelta delta = rebuild(kind.isInstance(old) ? old : null, kind, (Map<String, Object>) m);
            if (delta instanceof VecDelta.Stepped stepped && stepped.steps().isEmpty())
                throw new IllegalArgumentException("Expected at least one delta step");
            return delta;
        }
        if (t == BitSet.class) return BitSet.valueOf((long[]) fromLua(v, long[].class, null));
        if (t.isArray() && v instanceof List<?> list) {
            Object arr = Array.newInstance(t.componentType(), list.size());
            for (int i = 0; i < list.size(); i++) {
                Object prev = old != null && Array.getLength(old) > i ? Array.get(old, i) : null;
                Array.set(arr, i, fromLua(list.get(i), t.componentType(), prev));
            }
            return arr;
        }
        if ((Collection.class.isAssignableFrom(t) || t == Iterable.class) && v instanceof List<?> list) {
            Type element = t == IntList.class ? Integer.class : argument(type, 0);
            if (Packet.class.isAssignableFrom(raw(element)) && list.size() > BundlerInfo.BUNDLE_SIZE_LIMIT)
                throw new IllegalArgumentException("Bundle exceeds " + BundlerInfo.BUNDLE_SIZE_LIMIT + " children");
            Collection values;
            if (t == IntList.class) values = new IntArrayList();
            else if (t == EnumSet.class) values = EnumSet.noneOf((Class) raw(element));
            else values = Set.class.isAssignableFrom(t) ? new LinkedHashSet<>() : new ArrayList<>();
            if (!t.isInstance(values)) throw new IllegalArgumentException("Unsupported collection " + t.getSimpleName());
            for (int i = 0; i < list.size(); i++) {
                Object prev = old instanceof List<?> before && i < before.size() ? before.get(i) : null;
                try { values.add(fromLua(list.get(i), element, prev)); }
                catch (RuntimeException e) { throw new IllegalArgumentException("Element " + (i + 1) + ": " + e.getMessage(), e); }
            }
            return values;
        }
        if (Map.class.isAssignableFrom(t) && t.isAssignableFrom(LinkedHashMap.class)) {
            Map<Object, Object> result = new LinkedHashMap<>();
            if (v instanceof List<?> list && list.isEmpty()) return result;
            if (!(v instanceof Map<?, ?> map)) throw new IllegalArgumentException("Expected a map");
            for (var e : map.entrySet()) {
                Object k = fromLua(e.getKey(), argument(type, 0), null);
                result.put(k, fromLua(e.getValue(), argument(type, 1), old instanceof Map<?, ?> before ? before.get(k) : null));
            }
            return result;
        }
        if (v instanceof Map<?, ?> map && Packet.class.isAssignableFrom(t)) {
            Class<?> child = PacketSpy.classFor(String.valueOf(map.get("Class")), false);
            if (BundlePacket.class.isAssignableFrom(child) || BundleDelimiterPacket.class.isAssignableFrom(child)
                    || PacketSpy.otherPhase(child) || !className(child).startsWith("Clientbound"))
                throw new IllegalArgumentException("Expected an incoming play packet inside the bundle, got " + className(child));
            Object nested = map.get("Fields");
            if (nested instanceof List<?> empty && empty.isEmpty()) nested = Map.of();
            if (!(nested instanceof Map<?, ?> fields)) throw new IllegalArgumentException("Expected {Class = name, Fields = {...}}");
            Packet<?> packet = rebuild(null, child, (Map<String, Object>) fields);
            if (packet.isTerminal()) throw new IllegalArgumentException("Protocol transition inside bundle: " + className(child));
            return packet;
        }
        if (v instanceof List<?> empty && empty.isEmpty() && t.isRecord())
            return rebuild(old, t, Map.of());
        if (v instanceof Map<?, ?> map && (t.isRecord() || old != null && old.getClass().getName().startsWith("net.minecraft.")))
            return rebuild(old, old == null ? t : old.getClass(), (Map<String, Object>) map);
        if (t.isInstance(v)) return v;
        throw new IllegalArgumentException("Cannot set " + t.getSimpleName() + " from " + v.getClass().getSimpleName());
    }

    private static Object defaultOf(Class<?> t) {
        if (t == boolean.class) return false;
        if (t == char.class) return '\0';
        if (t == float.class) return 0f;
        if (t == double.class) return 0d;
        if (t == long.class) return 0L;
        if (t == int.class) return 0;
        if (t == short.class) return (short) 0;
        return (byte) 0;
    }

    private static sun.misc.Unsafe unsafe;

    private static Object allocate(Class<?> c) throws Exception {
        if (unsafe == null) {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = (sun.misc.Unsafe) f.get(null);
        }
        return unsafe.allocateInstance(c);
    }

    private static Object field(Class<?> owner, String name, Type type, Map<String, Object> input, Object old, boolean create) {
        try {
            Class<?> t = raw(type);
            Object supplied = input.get(name);
            if (supplied == null || supplied instanceof Map<?, ?> m && Boolean.FALSE.equals(m.get("Present"))) {
                if ((create || input.containsKey(name)) && NULLABLE.get(owner).contains(name)) return null;
            }
            if (owner == ClientboundSetEntityDataPacket.class && name.equals("packedItems")
                    && supplied instanceof Map<?, ?> changes && changes.containsKey("Patch"))
                return PacketMetadata.patchMetadata(old, changes);
            if (input.containsKey(name)) return fromLua(supplied, type, old);
            if (!create) return old;
            if (t.isPrimitive()) return defaultOf(t);
            if (t == Optional.class || t == OptionalInt.class) return fromLua(null, type, null);
            if (t == ItemStack.class) return ItemStack.EMPTY;
            if (t == VecDelta.class) return VecDelta.ZERO;
            if (Collection.class.isAssignableFrom(t) || Map.class.isAssignableFrom(t) || t.isArray())
                return fromLua(List.of(), type, null);
            throw new IllegalArgumentException("Missing " + t.getSimpleName() + " field");
        } catch (RuntimeException e) {
            throw fieldError(owner, name, e);
        }
    }

    private static Object movement(Class<?> c, Map<String, Object> fields) {
        double x = (double) fields.get("x"), y = (double) fields.get("y"), z = (double) fields.get("z");
        float yaw = (float) fields.get("yRot"), pitch = (float) fields.get("xRot");
        boolean ground = (boolean) fields.get("onGround"), collision = (boolean) fields.get("horizontalCollision");
        if (c == ServerboundMovePlayerPacket.Pos.class) return new ServerboundMovePlayerPacket.Pos(x, y, z, ground, collision);
        if (c == ServerboundMovePlayerPacket.PosRot.class) return new ServerboundMovePlayerPacket.PosRot(x, y, z, yaw, pitch, ground, collision);
        if (c == ServerboundMovePlayerPacket.Rot.class) return new ServerboundMovePlayerPacket.Rot(yaw, pitch, ground, collision);
        return new ServerboundMovePlayerPacket.StatusOnly(ground, collision);
    }

    /** A copy of {@code src} (or a blank object of class {@code c}) with some fields replaced. */
    @SuppressWarnings("unchecked")
    static <T> T rebuild(Object src, Class<?> c, Map<String, Object> ov) {
        try {
            List<Field> fields = allFields(c);
            if (ov == null) throw new IllegalArgumentException("Expected a table of fields for " + className(c));
            for (String key : ov.keySet()) {
                if (fields.stream().noneMatch(f -> f.getName().equals(key)))
                    throw new IllegalArgumentException(className(c) + " has no field '" + key + "'. Available: "
                        + fields.stream().map(Field::getName).toList());
            }
            // Unit codecs for fieldless packets compare against the canonical instance.
            if (fields.isEmpty() && Packet.class.isAssignableFrom(c)) {
                for (Field f : c.getFields()) {
                    if (f.getName().equals("INSTANCE") && f.getType() == c && Modifier.isStatic(f.getModifiers()))
                        return (T) f.get(null);
                }
            }
            if (c.isRecord()) {
                RecordComponent[] rc = c.getRecordComponents();
                Class<?>[] types = new Class<?>[rc.length];
                Object[] args = new Object[rc.length];
                for (int i = 0; i < rc.length; i++) {
                    types[i] = rc[i].getType();
                    Object old = null;
                    if (src != null) { var acc = rc[i].getAccessor(); acc.setAccessible(true); old = acc.invoke(src); }
                    args[i] = field(c, rc[i].getName(), rc[i].getGenericType(), ov, old, src == null);
                }
                Constructor<?> ctor = c.getDeclaredConstructor(types);
                ctor.setAccessible(true);
                return (T) ctor.newInstance(args);
            }
            Map<String, Object> values = new LinkedHashMap<>();
            for (Field f : fields) values.put(f.getName(), field(c, f.getName(), f.getGenericType(), ov,
                src == null ? null : f.get(src), src == null));
            if (ServerboundMovePlayerPacket.class.isAssignableFrom(c)) return (T) movement(c, values);
            if (ClientboundMoveEntityPacket.class.isAssignableFrom(c) && src == null) {
                int id = (int) values.get("entityId");
                VecDelta delta = (VecDelta) values.get("delta");
                byte yaw = (byte) values.get("yRot"), pitch = (byte) values.get("xRot");
                boolean ground = (boolean) values.get("onGround");
                if (c == ClientboundMoveEntityPacket.Pos.class) return (T) new ClientboundMoveEntityPacket.Pos(id, delta, ground);
                if (c == ClientboundMoveEntityPacket.PosRot.class) return (T) new ClientboundMoveEntityPacket.PosRot(id, delta, yaw, pitch, ground);
                if (c == ClientboundMoveEntityPacket.Rot.class) return (T) new ClientboundMoveEntityPacket.Rot(id, yaw, pitch, ground);
            }
            Object out = allocate(c);
            for (Field f : fields) f.set(out, values.get(f.getName()));
            return (T) out;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IllegalArgumentException("Could not build " + className(c) + ": " + e.getCause());
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not build " + className(c) + ": " + e);
        }
    }
}
