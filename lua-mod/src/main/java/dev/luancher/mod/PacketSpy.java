package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * The packet spy behind PacketService.StartCapture / GetPackets / GetFields / Resend / Process / Create:
 * every packet is kept (with its real object) in a ring buffer while some code captures, so code can read
 * any packet's fields, send it again with changed fields, or build a packet from scratch.
 */
public final class PacketSpy {
    private PacketSpy() {}

    record Entry(long seq, boolean out, String name, Packet<?> packet, long time, boolean blocked) {}

    private static final int MAX = 20000;
    private static final ArrayDeque<Entry> BUFFER = new ArrayDeque<>();
    private static final Map<Long, Entry> STORED = new ConcurrentHashMap<>();   // packets made by Create / Modify
    /** Every packet class seen, by its name (move_player_pos) and its class name (ServerboundMovePlayerPacket$Pos). */
    private static final Map<String, Class<?>> CLASSES = new ConcurrentHashMap<>();
    private static final Set<LuaScript> CAPTURING = ConcurrentHashMap.newKeySet();
    private static long seq = 0;
    private static final long START = System.currentTimeMillis();
    /** Set while Luancher itself sends a packet, so the packet is not blocked or changed again. */
    static final ThreadLocal<Boolean> RAW = ThreadLocal.withInitial(() -> false);
    private static final Gson GSON = new Gson();

    static boolean owns(LuaScript s) { return CAPTURING.contains(s); }

    static void releaseOwnedBy(LuaScript s) {
        CAPTURING.remove(s);
        if (CAPTURING.isEmpty()) synchronized (BUFFER) { BUFFER.clear(); }
    }

    /** Called for every client packet (network or main thread). */
    static void capture(Packet<?> p, boolean out, boolean blocked) {
        String name = PacketHooks.name(p);
        CLASSES.putIfAbsent(name, p.getClass());
        CLASSES.putIfAbsent(className(p.getClass()), p.getClass());
        if (CAPTURING.isEmpty()) return;
        synchronized (BUFFER) {
            BUFFER.addLast(new Entry(++seq, out, name, p, System.currentTimeMillis() - START, blocked));
            while (BUFFER.size() > MAX) BUFFER.removeFirst();
        }
    }

    static String className(Class<?> c) {
        String n = c.getName();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? n : n.substring(dot + 1);
    }

    private static Entry find(long id) {
        Entry e = STORED.get(id);
        if (e != null) return e;
        synchronized (BUFFER) {
            for (Entry x : BUFFER) if (x.seq == id) return x;
        }
        throw new IllegalArgumentException("Packet #" + id + " is no longer kept (capture more recently or keep fewer packets)");
    }

    private static Map<String, Object> summary(Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", (double) e.seq);
        m.put("Direction", e.out ? "Outgoing" : "Incoming");
        m.put("Name", e.name);
        m.put("Class", className(e.packet.getClass()));
        m.put("Time", e.time / 1000.0);
        m.put("Blocked", e.blocked);
        return m;
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("spyStart", (sc, l) -> { CAPTURING.add(sc); return of((double) seq); });
        // Stop keeps what was captured (fields, Resend and ToCode still work); it is freed when the script ends or on ClearCapture.
        n.put("spyStop", (sc, l) -> { CAPTURING.remove(sc); return NONE; });
        n.put("spySeq", (sc, l) -> of((double) seq));
        n.put("spyClear", (sc, l) -> { synchronized (BUFFER) { BUFFER.clear(); } STORED.clear(); return NONE; });
        // spyList(fromSeq, toSeq, nameFilter, direction, limit): newest last
        n.put("spyList", (sc, l) -> {
            long from = l.isNoneOrNil(1) ? 0 : (long) l.toNumber(1);
            long to = l.isNoneOrNil(2) ? Long.MAX_VALUE : (long) l.toNumber(2);
            String filter = l.isNoneOrNil(3) ? "" : str(l, 3).toLowerCase();
            String dir = l.isNoneOrNil(4) ? "" : str(l, 4).toLowerCase();
            int limit = l.isNoneOrNil(5) ? 500 : (int) l.toNumber(5);
            List<Object> out = new ArrayList<>();
            List<Entry> copy;
            synchronized (BUFFER) { copy = new ArrayList<>(BUFFER); }
            for (int i = copy.size() - 1; i >= 0 && out.size() < limit; i--) {
                Entry e = copy.get(i);
                if (e.seq <= from || e.seq > to) continue;
                if (!dir.isEmpty() && (dir.startsWith("out") != e.out)) continue;
                if (!filter.isEmpty() && !e.name.contains(filter) && !className(e.packet.getClass()).toLowerCase().contains(filter)) continue;
                out.add(0, summary(e));
            }
            return of(out);
        });
        n.put("spyInfo", (sc, l) -> of(summary(find((long) l.toNumber(1)))));
        n.put("spyFields", (sc, l) -> of(fields(find((long) l.toNumber(1)).packet, 0)));
        n.put("spyText", (sc, l) -> of(String.valueOf(find((long) l.toNumber(1)).packet)));
        // spyModify(id, json overrides) -> id of a new stored packet (not sent)
        n.put("spyModify", (sc, l) -> {
            Entry e = find((long) l.toNumber(1));
            Packet<?> copy = rebuild(e.packet, e.packet.getClass(), overrides(l, 2));
            return of((double) store(copy, e.out));
        });
        // spySend(id, json overrides?) sends an outgoing packet again / handles an incoming one again
        n.put("spySend", (sc, l) -> {
            Entry e = find((long) l.toNumber(1));
            Map<String, Object> ov = overrides(l, 2);
            Packet<?> p = ov.isEmpty() ? e.packet : rebuild(e.packet, e.packet.getClass(), ov);
            if (e.out) send(p); else process(p);
            return NONE;
        });
        n.put("spyProcess", (sc, l) -> { process(find((long) l.toNumber(1)).packet); return NONE; });
        // spyCreate(nameOrClass, json fields, "out"|"in") -> stored id
        n.put("spyCreate", (sc, l) -> {
            Class<?> c = classFor(str(l, 1));
            Packet<?> p = rebuild(null, c, overrides(l, 2));
            boolean out = l.isNoneOrNil(3) ? className(c).startsWith("Serverbound") || !className(c).startsWith("Clientbound") : str(l, 3).startsWith("out");
            return of((double) store(p, out));
        });
        n.put("spyClasses", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            CLASSES.forEach((k, v) -> { if (!k.contains("$") && !Character.isUpperCase(k.charAt(0))) out.add(k + "=" + className(v)); });
            out.sort(null);
            return of(out);
        });
        n.put("spyFieldTypes", (sc, l) -> {
            Class<?> c = classFor(str(l, 1));
            Map<String, Object> m = new LinkedHashMap<>();
            for (Field f : allFields(c)) m.put(f.getName(), f.getType().getSimpleName());
            return of(m);
        });
    }

    /** Keeps a packet so Lua can read it by id (HookService). */
    static long keep(Packet<?> p, boolean out) { return store(p, out); }

    /** A copy of the packet with the fields from a JSON object changed. */
    static Packet<?> rebuildJson(Packet<?> p, String json) {
        Map<String, Object> ov = GSON.fromJson(json, new TypeToken<LinkedHashMap<String, Object>>() {}.getType());
        return ov == null || ov.isEmpty() ? p : rebuild(p, p.getClass(), ov);
    }

    private static long store(Packet<?> p, boolean out) {
        long id;
        synchronized (BUFFER) { id = ++seq; }
        STORED.put(id, new Entry(id, out, PacketHooks.name(p), p, System.currentTimeMillis() - START, false));
        if (STORED.size() > 2000) STORED.keySet().stream().sorted().limit(500).toList().forEach(STORED::remove);
        return id;
    }

    /** Sends a packet as it is. Position packets wait for a free tick (one per tick, or the server kicks). */
    static void send(Packet<?> p) {
        if (Minecraft.getInstance().getConnection() == null) throw new IllegalStateException("Not connected to a server");
        if (PacketHooks.isPositionPacket(p)) PacketHooks.sendMove(p, null);
        else sendRaw(p);
    }

    static void sendRaw(Packet<?> p) {
        var c = Minecraft.getInstance().getConnection();
        if (c == null) return;
        RAW.set(true);
        try { c.send(p); } finally { RAW.set(false); }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void process(Packet<?> p) {
        var c = Minecraft.getInstance().getConnection();
        if (c == null) throw new IllegalStateException("Not connected to a server");
        RAW.set(true);
        try { ((Packet) p).handle(c); } finally { RAW.set(false); }
    }

    private static Map<String, Object> overrides(party.iroiro.luajava.Lua l, int i) {
        if (l.isNoneOrNil(i)) return Map.of();
        Map<String, Object> m = GSON.fromJson(str(l, i), new TypeToken<LinkedHashMap<String, Object>>() {}.getType());
        return m == null ? Map.of() : m;
    }

    private static Class<?> classFor(String name) {
        Class<?> c = CLASSES.get(name);
        if (c != null) return c;
        for (String pkg : new String[]{"game", "common", "ping", "status", "login", "configuration", "cookie"}) {
            try { return Class.forName("net.minecraft.network.protocol." + pkg + "." + name); } catch (ClassNotFoundException ignored) {}
        }
        throw new IllegalArgumentException("Unknown packet: " + name + " (use a name seen in the spy, e.g. move_player_pos, or a class like ServerboundSetCarriedItemPacket)");
    }

    // ------------------------------------------------------------------ reflection

    static List<Field> allFields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        List<Class<?>> chain = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class && k != Record.class; k = k.getSuperclass()) chain.add(0, k);
        for (Class<?> k : chain) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try { f.setAccessible(true); out.add(f); } catch (Throwable ignored) {}
            }
        }
        return out;
    }

    static Map<String, Object> fields(Object o, int depth) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Field f : allFields(o.getClass())) {
            try { m.put(f.getName(), toLua(f.get(o), depth + 1)); } catch (Throwable t) { m.put(f.getName(), "?"); }
        }
        return m;
    }

    static Object toLua(Object v, int depth) {
        if (v == null) return null;
        if (v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Number num) return num.doubleValue();
        if (v instanceof Character ch) return String.valueOf(ch);
        if (v instanceof Enum<?> e) return e.name();
        if (v instanceof Vec3 p) return EntityData.vec(p.x, p.y, p.z);
        if (v instanceof BlockPos p) return EntityData.vec(p.getX(), p.getY(), p.getZ());
        if (v instanceof Identifier id) return id.toString();
        if (v instanceof ResourceKey<?> k) return k.identifier().toString();
        if (v instanceof Holder<?> h) return h.unwrapKey().map(k -> k.identifier().toString()).orElse(String.valueOf(h.value()));
        if (v instanceof Component c) return c.getString();
        if (v instanceof UUID u) return u.toString();
        if (v instanceof ItemStack s) return s.isEmpty() ? "empty" : EntityData.itemData(s);
        if (v instanceof Optional<?> opt) return opt.map(x -> toLua(x, depth)).orElse(null);
        if (depth > 3) return String.valueOf(v);
        if (v instanceof Collection<?> col) {
            List<Object> out = new ArrayList<>();
            for (Object x : col) { if (out.size() >= 64) break; out.add(toLua(x, depth + 1)); }
            return out;
        }
        if (v instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : map.entrySet()) { if (out.size() >= 64) break; out.put(String.valueOf(e.getKey()), toLua(e.getValue(), depth + 1)); }
            return out;
        }
        if (v.getClass().isArray()) {
            List<Object> out = new ArrayList<>();
            int len = Math.min(Array.getLength(v), 64);
            for (int i = 0; i < len; i++) out.add(toLua(Array.get(v, i), depth + 1));
            return out;
        }
        String pkg = v.getClass().getPackageName();
        if (pkg.startsWith("net.minecraft") && !pkg.startsWith("net.minecraft.client")) {
            Map<String, Object> f = fields(v, depth);
            if (!f.isEmpty() && f.size() <= 24) return f;
        }
        return String.valueOf(v);
    }

    /** Converts a JSON / Lua value to a field's type. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static Object fromLua(Object v, Class<?> t, Object old) {
        if (v == null) return t.isPrimitive() ? defaultOf(t) : null;
        if (t == int.class || t == Integer.class) return ((Number) v).intValue();
        if (t == double.class || t == Double.class) return ((Number) v).doubleValue();
        if (t == float.class || t == Float.class) return ((Number) v).floatValue();
        if (t == long.class || t == Long.class) return ((Number) v).longValue();
        if (t == short.class || t == Short.class) return ((Number) v).shortValue();
        if (t == byte.class || t == Byte.class) return ((Number) v).byteValue();
        if (t == boolean.class || t == Boolean.class) return v instanceof Boolean b ? b : ((Number) v).doubleValue() != 0;
        if (t == String.class) return String.valueOf(v);
        if (t.isEnum()) return Enum.valueOf((Class<Enum>) t, String.valueOf(v).toUpperCase());
        if (t == UUID.class) return UUID.fromString(String.valueOf(v));
        if (t == Identifier.class) return Identifier.parse(String.valueOf(v));
        if (t == Component.class) return Component.literal(String.valueOf(v));
        if (v instanceof Map<?, ?> m && m.containsKey("X")) {
            double x = ((Number) m.get("X")).doubleValue(), y = ((Number) m.get("Y")).doubleValue(), z = ((Number) m.get("Z")).doubleValue();
            if (t == Vec3.class) return new Vec3(x, y, z);
            if (t == BlockPos.class) return BlockPos.containing(x, y, z);
        }
        if (v instanceof Map<?, ?> m && old != null && !t.isPrimitive()) return rebuild(old, old.getClass(), (Map<String, Object>) m);
        if (t.isInstance(v)) return v;
        throw new IllegalArgumentException("Cannot set a " + t.getSimpleName() + " field from " + v);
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

    /** A copy of {@code src} (or a blank object of class {@code c}) with some fields replaced. */
    @SuppressWarnings("unchecked")
    static <T> T rebuild(Object src, Class<?> c, Map<String, Object> ov) {
        try {
            for (String k : ov.keySet()) {
                boolean known = false;
                for (Field f : allFields(c)) if (f.getName().equals(k)) { known = true; break; }
                if (!known) throw new IllegalArgumentException(className(c) + " has no field \"" + k + "\"");
            }
            if (c.isRecord()) {
                RecordComponent[] rc = c.getRecordComponents();
                Class<?>[] types = new Class<?>[rc.length];
                Object[] args = new Object[rc.length];
                for (int i = 0; i < rc.length; i++) {
                    types[i] = rc[i].getType();
                    Object old = null;
                    if (src != null) { var acc = rc[i].getAccessor(); acc.setAccessible(true); old = acc.invoke(src); }
                    args[i] = ov.containsKey(rc[i].getName()) ? fromLua(ov.get(rc[i].getName()), types[i], old)
                        : (old != null || !types[i].isPrimitive() ? old : defaultOf(types[i]));
                }
                Constructor<?> ctor = c.getDeclaredConstructor(types);
                ctor.setAccessible(true);
                return (T) ctor.newInstance(args);
            }
            Object out = allocate(c);
            for (Field f : allFields(c)) {
                Object old = src == null ? null : f.get(src);
                Object val = ov.containsKey(f.getName()) ? fromLua(ov.get(f.getName()), f.getType(), old) : old;
                if (val == null && f.getType().isPrimitive()) continue;
                f.set(out, val);
            }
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
