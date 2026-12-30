package dev.luancher.mod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeBookCategory;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.PacketSpy.className;

/** Reflection cache, schemas, bounded Lua previews and lossless exports. No capture state. */
final class PacketFields {
    private PacketFields() {}

    static Map<String, Object> schema(Class<?> c) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Field f : allFields(c)) {
            Class<?> type = f.getType();
            Type generic = f.getGenericType();
            boolean optional = type == Optional.class || type == OptionalInt.class;
            var entry = new LinkedHashMap<String, Object>();
            entry.put("Type", type.getSimpleName());
            entry.put("GenericType", generic.getTypeName());
            entry.put("Nullable", NULLABLE.get(c).contains(f.getName()));
            entry.put("Optional", optional);
            Class<?> element = type;
            if (optional || Iterable.class.isAssignableFrom(type) || type.isArray()) {
                Type target = type.isArray() ? type.componentType() : type == OptionalInt.class ? int.class : argument(generic, 0);
                entry.put("ElementType", target.getTypeName());
                element = raw(target);
            }
            if (element.isEnum()) {
                List<String> options = new ArrayList<>();
                // Inspect fields without running the enum's static initializer.
                for (Field v : element.getDeclaredFields()) if (v.isEnumConstant()) options.add(v.getName());
                entry.put("EnumValues", options);
            }
            result.put(f.getName(), entry);
        }
        return result;
    }

    private static final ClassValue<List<Field>> FIELDS = new ClassValue<>() {
        @Override protected List<Field> computeValue(Class<?> c) {
            List<Field> out = new ArrayList<>();
            Class<?> parent = c.getSuperclass();
            if (parent != null && parent != Object.class && parent != Record.class) out.addAll(get(parent));
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic() && f.trySetAccessible()) out.add(f);
            }
            return List.copyOf(out);
        }
    };

    static List<Field> allFields(Class<?> c) { return FIELDS.get(c); }

    static final ClassValue<Map<String, Field>> FIELD_INDEX = new ClassValue<>() {
        @Override protected Map<String, Field> computeValue(Class<?> c) {
            var fields = new java.util.HashMap<String, Field>();
            for (Field f : allFields(c)) fields.put(f.getName(), f);
            return Map.copyOf(fields);
        }
    };

    // Resolve only the requested branch. A chunk's byte array can be several MiB, so converting
    // all sibling fields just to inspect a small range is prohibitively expensive.
    static Object fieldPath(Packet<?> packet, String path) {
        if (path.length() > 512) throw new IllegalArgumentException("GetField: path too long");
        String[] parts = path.split("\\.", -1);
        if (parts.length > 16) throw new IllegalArgumentException("GetField: path too deep");
        Object current = packet;
        for (String part : parts) {
            if (current instanceof Optional<?> opt) current = opt.orElse(null);
            if (current == null) return null;
            if (current instanceof CustomPacketPayload payload && part.equals("Channel")) {
                current = payload.type().id().toString();
            } else if (current instanceof Vector3fc || current instanceof Quaternionfc) {
                var axes = transformFields(current);
                current = axes.get(part.toUpperCase(Locale.ROOT));
                if (current == null) throw new IllegalArgumentException("Expected a transform component from " + axes.keySet());
            } else if (current instanceof List<?> || current.getClass().isArray()) {
                int i;
                try { i = Integer.parseInt(part); }
                catch (NumberFormatException e) { throw new IllegalArgumentException("GetField: expected a one-based index at " + part); }
                int length = current instanceof List<?> list ? list.size() : Array.getLength(current);
                if (i < 1 || i > length) throw new IllegalArgumentException("GetField: index " + i + " outside 1.." + length);
                current = current instanceof List<?> list ? list.get(i - 1) : Array.get(current, i - 1);
            } else if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else if (current instanceof net.minecraft.nbt.CompoundTag tag) {
                current = tag.get(part);
            } else {
                Class<?> c = current.getClass();
                if (!(current instanceof Packet<?>) && !c.isRecord()
                        && !(current instanceof net.minecraft.core.Vec3i) && !(current instanceof net.minecraft.world.phys.Vec3)
                        && !(current instanceof ArgumentTypeInfo.Template<?>)
                        && !(current instanceof net.minecraft.nbt.Tag) && !c.getPackageName().startsWith("net.minecraft.network.protocol."))
                    throw new IllegalArgumentException("GetField: cannot read inside " + className(c));
                Field match = null;
                for (Field f : allFields(c)) {
                    if (part.equals(f.getName())) { match = f; break; }
                    if (part.length() == 1 && "XYZ".contains(part) && part.equalsIgnoreCase(f.getName())) match = f;
                }
                if (match == null)
                    throw new IllegalArgumentException(className(c) + " has no field '" + part + "'. Available: "
                        + allFields(c).stream().map(Field::getName).toList());
                try { current = match.get(current); }
                catch (IllegalAccessException e) { throw fieldError(c, part, e); }
            }
        }
        return current;
    }

    static Object[] range(Object target, int start, int count) {
        if (target instanceof Optional<?> opt) target = opt.orElse(null);
        if (target == null || !(target instanceof List<?>) && !target.getClass().isArray())
            throw new IllegalArgumentException("GetField: a range requires a list or array");
        int length = target instanceof List<?> list ? list.size() : Array.getLength(target);
        if (start < 1 || start - 1 > length || count < 0 || count > 512)
            throw new IllegalArgumentException("GetField: start must be 1.." + ((long) length + 1) + " and count 0..512");
        List<Object> page = new ArrayList<>();
        View view = new View(false);
        for (int i = start - 1; i < length && page.size() < count; i++) {
            Object v = target instanceof List<?> list ? list.get(i) : Array.get(target, i);
            page.add(value(v, 1, view));
        }
        return of(page, length);
    }

    // Ordinary reads are bounded previews. Export must be complete or fail, never replay a prefix.
    static final class View {
        final boolean export;
        int left = 8192;
        View(boolean export) { this.export = export; }
        String truncated() {
            if (export) throw new IllegalArgumentException("Packet too large for ToCode. Use Modify or Resend on its id.");
            return "<truncated>";
        }
    }

    /** Cheap row preview: no reflection into nested objects, item components or chunk buffers. */
    static Map<String, Object> preview(Packet<?> packet) {
        Map<String, Object> result = new LinkedHashMap<>();
        View view = new View(false);
        for (Field f : allFields(packet.getClass())) {
            try {
                Object v = f.get(packet);
                if (v instanceof String text && text.length() > 100) v = text.substring(0, 100) + "...";
                if (v instanceof Number || v instanceof Boolean || v instanceof String || v instanceof Enum<?>
                        || v instanceof BlockPos || v instanceof Vec3 || v instanceof UUID || v instanceof Identifier)
                    result.put(f.getName(), value(v, 1, view));
            } catch (IllegalAccessException ignored) {}
        }
        return result;
    }

    static Map<String, Object> fields(Object o, int depth, View view) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Field f : allFields(o.getClass())) {
            try { result.put(f.getName(), value(f.get(o), depth + 1, view)); }
            catch (Exception ex) {
                if (view.export) throw fieldError(o.getClass(), f.getName(), ex);
                result.put(f.getName(), "?");
            }
        }
        return result;
    }

    static Object toLua(Object v, int depth) { return value(v, depth, new View(false)); }

    private static Map<String, Object> transformFields(Object value) {
        if (value instanceof Vector3fc p) return EntityData.vec(p.x(), p.y(), p.z());
        var q = (Quaternionfc) value;
        return Map.of("X", q.x(), "Y", q.y(), "Z", q.z(), "W", q.w());
    }

    static Object value(Object v, int depth, View view) {
        if (depth > 10 || --view.left < 0) return view.truncated();
        if (v == null || v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Long n && view.export && (n > 9007199254740991L || n < -9007199254740991L)) return n.toString();
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof Enum<?> e && !(view.export && v instanceof SlotDisplay)) return e.name();
        // Preserve the text preview for existing scripts. GetField(..., true) exposes exact components.
        if (view.export && (v instanceof Vector3fc || v instanceof Quaternionfc)) return transformFields(v);
        if (v instanceof Vec3 p) return EntityData.vec(p.x, p.y, p.z);
        if (v instanceof BlockPos p) return EntityData.vec(p.getX(), p.getY(), p.getZ());
        if (v instanceof Identifier || v instanceof UUID || v instanceof Character || v instanceof Instant) return v.toString();
        if (v instanceof ResourceKey<?> k) return view.export ? k.registry() + "|" + k.identifier() : k.identifier().toString();
        if (v instanceof Holder<?> h) {
            if (h.unwrapKey().isPresent()) return value(h.unwrapKey().get(), depth, view);
            if (view.export) throw new IllegalArgumentException("Unregistered holder. Use Modify or Resend.");
            return String.valueOf(h.value());
        }
        // Preserve the existing preview for GetFields. SNBT carries list element types and numeric suffixes.
        if (view.export && v instanceof Tag tag) return Map.of("Snbt", tag.toString());
        if (v instanceof Component c) {
            if (!view.export) return c.getString();
            String text = c.tryCollapseToString();
            if (text != null) return text;
            requireRegistry("styled text");
            var ops = Minecraft.getInstance().getConnection().registryAccess().createSerializationContext(JsonOps.INSTANCE);
            return Map.of("Json", ComponentSerialization.CODEC.encodeStart(ops, c).getOrThrow().toString());
        }
        if (v instanceof ItemStack stack) {
            if (stack.isEmpty()) return "empty";
            if (view.export) {
                requireRegistry("item NBT");
                return Map.of("Nbt", NbtApi.encode(stack).toString());
            }
            return EntityData.itemData(stack);
        }
        if (view.export) {
            if (v instanceof EntityReference<?> ref) return ref.getUUID().toString();
            if (v instanceof BlockState state) return BlockStateParser.serialize(state);
            Registry<?> registry = fieldRegistry(v.getClass());
            if (registry != null) return registryId(registry, v);
            Codec<Object> codec = fieldCodec(v.getClass());
            if (codec != null) return Map.of("Json", codec.encodeStart(fieldRegistries().createSerializationContext(JsonOps.INSTANCE), v).getOrThrow().toString());
        }
        if (v instanceof Optional<?> opt) {
            if (opt.isPresent()) return value(opt.get(), depth + 1, view);
            return view.export ? Map.of("Present", false) : null;
        }
        if (v instanceof OptionalInt opt) {
            if (opt.isPresent()) return opt.getAsInt();
            return view.export ? Map.of("Present", false) : null;
        }
        if (v instanceof BitSet bits) return value(bits.toLongArray(), depth + 1, view);
        if (v instanceof Iterable<?> values) {
            List<Object> out = new ArrayList<>();
            for (Object x : values) {
                // Keep previews homogeneous for scripts iterating numeric IDs or packet children.
                if (!view.export && (view.left <= 0 || out.size() >= 512)) break;
                out.add(value(x, depth + 1, view));
            }
            return out;
        }
        if (v instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                if (view.left <= 0 || !view.export && out.size() >= 512) { out.put("...", view.truncated()); break; }
                Object key = entry.getKey();
                if (key instanceof Holder<?> || key instanceof ResourceKey<?> || key instanceof Enum<?>) key = value(key, depth + 1, view);
                out.put(String.valueOf(key), value(entry.getValue(), depth + 1, view));
            }
            return out;
        }
        if (v.getClass().isArray()) {
            List<Object> out = new ArrayList<>();
            int len = Array.getLength(v);
            for (int i = 0; i < len; i++) {
                if (!view.export && (view.left <= 0 || i >= 512)) break;
                out.add(value(Array.get(v, i), depth + 1, view));
            }
            return out;
        }
        if (v instanceof BrandPayload payload)
            return Map.of("Channel", payload.type().id().toString(), "brand", payload.brand());
        if (v instanceof Packet<?> packet) {
            Map<String, Object> child = fields(packet, depth, view);
            // 0.6.0 scripts read child.health directly. Only exports need the strict creation shape.
            Map<String, Object> result = view.export ? new LinkedHashMap<>() : new LinkedHashMap<>(child);
            result.put("Class", className(packet.getClass()));
            result.put("Fields", child);
            return result;
        }
        String pkg = v.getClass().getPackageName();
        if (v.getClass().isRecord() || pkg.startsWith("net.minecraft.") && !pkg.startsWith("net.minecraft.client.")) {
            if (!allFields(v.getClass()).isEmpty() && allFields(v.getClass()).size() <= 32) return fields(v, depth, view);
        }
        if (view.export) throw new IllegalArgumentException("Cannot export " + className(v.getClass()) + ". Use Modify or Resend.");
        return String.valueOf(v);
    }

    static Type argument(Type type, int i) {
        return type instanceof ParameterizedType pt ? pt.getActualTypeArguments()[i] : Object.class;
    }

    static Class<?> raw(Type type) {
        if (type instanceof ParameterizedType p) return raw(p.getRawType());
        if (type instanceof java.lang.reflect.WildcardType wildcard) return raw(wildcard.getUpperBounds()[0]);
        return type instanceof Class<?> c ? c : Object.class;
    }

    static IllegalArgumentException fieldError(Class<?> c, String key, Exception e) {
        return new IllegalArgumentException(className(c) + "." + key + ": " + e.getMessage(), e);
    }

    static final ClassValue<Set<String>> NULLABLE = new ClassValue<>() {
        @Override protected Set<String> computeValue(Class<?> c) {
            Set<String> names = new HashSet<>();
            for (Field f : allFields(c)) {
                if (f.getAnnotatedType().isAnnotationPresent(Nullable.class)) names.add(f.getName());
            }
            return Set.copyOf(names);
        }
    };

    static void requireRegistry(String value) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.getConnection() == null)
            throw new IllegalStateException("Join a world to convert " + value);
    }

    // Use the game's discriminators and registry IDs instead of reconstructing implementation fields.
    // These codecs apply to explicit exports/edits only. Passive capture never builds a registry context.
    @SuppressWarnings("unchecked")
    static Codec<Object> fieldCodec(Class<?> type) {
        Codec<?> codec;
        if (ParticleOptions.class.isAssignableFrom(type)) codec = ParticleTypes.CODEC;
        else if (RecipeDisplay.class.isAssignableFrom(type)) codec = RecipeDisplay.CODEC;
        else if (SlotDisplay.class.isAssignableFrom(type)) codec = SlotDisplay.CODEC;
        else if (type == Ingredient.class) codec = Ingredient.CODEC;
        else if (type == VillagerData.class) codec = VillagerData.CODEC;
        else if (ResolvableProfile.class.isAssignableFrom(type)) codec = ResolvableProfile.CODEC;
        else return null;
        return (Codec<Object>) codec;
    }

    static RegistryAccess fieldRegistries() {
        var mc = Minecraft.getInstance();
        var connection = mc == null ? null : mc.getConnection();
        return connection == null ? RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
            : connection.registryAccess();
    }

    static Registry<?> fieldRegistry(Class<?> type) {
        if (type == RecipeBookCategory.class) return BuiltInRegistries.RECIPE_BOOK_CATEGORY;
        if (EntityType.class.isAssignableFrom(type)) return BuiltInRegistries.ENTITY_TYPE;
        if (Block.class.isAssignableFrom(type)) return BuiltInRegistries.BLOCK;
        if (BlockEntityType.class.isAssignableFrom(type)) return BuiltInRegistries.BLOCK_ENTITY_TYPE;
        if (MenuType.class.isAssignableFrom(type)) return BuiltInRegistries.MENU;
        return null;
    }

    private static <T> String registryId(Registry<T> registry, Object value) {
        @SuppressWarnings("unchecked") T typed = (T) value;
        return registry.getResourceKey(typed).orElseThrow().identifier().toString();
    }
}
