package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.BundleDelimiterPacket;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.CommonPacketTypes;
import net.minecraft.network.protocol.configuration.ConfigurationPacketTypes;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.cookie.CookiePacketTypes;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.handshake.HandshakePacketTypes;
import net.minecraft.network.protocol.handshake.HandshakeProtocols;
import net.minecraft.network.protocol.login.LoginPacketTypes;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.ping.PingPacketTypes;
import net.minecraft.network.protocol.status.StatusPacketTypes;
import net.minecraft.network.protocol.status.StatusProtocols;
import net.minecraft.world.level.block.Block;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;
import static dev.luancher.mod.PacketFields.FIELD_INDEX;
import static dev.luancher.mod.PacketFields.View;
import static dev.luancher.mod.PacketFields.argument;
import static dev.luancher.mod.PacketFields.fieldError;
import static dev.luancher.mod.PacketFields.fieldPath;
import static dev.luancher.mod.PacketFields.fields;
import static dev.luancher.mod.PacketFields.preview;
import static dev.luancher.mod.PacketFields.range;
import static dev.luancher.mod.PacketFields.raw;
import static dev.luancher.mod.PacketFields.schema;
import static dev.luancher.mod.PacketFields.value;

/** The live capture is shared. Hook traffic must never evict a packet explicitly built by a script. */
public final class PacketSpy {
    private PacketSpy() {}

    private record Entry(long seq, boolean out, String name, Packet<?> packet, long time, boolean blocked,
                         boolean modified, LuaScript owner, int weight, long ordinal, long cost,
                         long bundleId, int bundleIndex, Trace trace) {}

    private record Edit(String script, int hookId, Packet<?> before, Packet<?> after) {}

    // One trace per intercepted packet, only during capture or event delivery. A nested send gets
    // its own trace. Retain packet versions, never a LuaScript or a large converted field table.
    static final class Trace {
        private List<Edit> edits;
        private int extraWeight;
        private boolean truncated;
        String reason, script;
        int hookId;

        void cancel(String reason, LuaScript owner, int id) {
            this.reason = reason;
            script = owner == null ? null : owner.name;
            hookId = id;
        }

        void edit(LuaScript owner, int id, Packet<?> before, Packet<?> after) {
            if (!recording && id != 0) return;
            if (edits == null) edits = new ArrayList<>(1);
            if (edits.size() >= 16) { truncated = true; return; }
            extraWeight += weight(before);
            edits.add(new Edit(owner == null ? "PacketService" : owner.name, id, before, after));
        }
    }

    private static Map<String, Object> changes(Entry e) {
        Trace trace = e.trace;
        List<Object> steps = new ArrayList<>();
        if (trace != null && trace.edits != null) {
            View view = new View(false);
            for (Edit edit : trace.edits) {
                List<Object> fields = new ArrayList<>();
                for (Field f : allFields(edit.before.getClass())) {
                    try {
                        Object a = f.get(edit.before), b = f.get(edit.after);
                        if (java.util.Objects.deepEquals(a, b)) continue;
                        Map<String, Object> delta = new LinkedHashMap<>();
                        delta.put("Field", f.getName());
                        delta.put("Before", value(a, 1, view));
                        delta.put("After", value(b, 1, view));
                        fields.add(delta);
                    } catch (Exception ex) { throw fieldError(edit.before.getClass(), f.getName(), ex); }
                }
                steps.add(Map.of("Script", edit.script, "HookId", edit.hookId, "Fields", fields));
            }
        }
        Map<String, Object> result = summary(e);
        result.put("Steps", steps);
        result.put("Truncated", trace != null && trace.truncated);
        return result;
    }

    // One lock for ids, stopped readers and eviction. Never call Lua or rebuild a packet under this lock.
    private static final Object LOCK = new Object();
    private static final Set<LuaScript> CAPTURING = new HashSet<>();
    private static final Map<LuaScript, Integer> READERS = new java.util.HashMap<>();
    private static final int CAPACITY = 20000;
    // Sparse ids also include Modify/Create and temporary hook handles. Cost and ordinal count only
    // recorded traffic, so a reader can detect real eviction without false gaps or a linear scan.
    private static final java.util.NavigableMap<Long, Entry> BY_COST = new java.util.TreeMap<>();
    private static long totalCost, worldEpoch;
    private static volatile boolean recording;
    private static volatile long seq;
    private static long generation, captured, session;
    private static final long START = System.nanoTime();
    private static final Gson GSON = new Gson();
    private static final Type OBJECT = new TypeToken<LinkedHashMap<String, Object>>() {}.getType();
    static final ThreadLocal<Boolean> RAW = ThreadLocal.withInitial(() -> false);

    // Keep at most 20k small packets. Charge extra units for chunks and lighting instead of
    // retaining thousands of large chunk buffers on a long trip. This is a weight, not a byte count.
    private static int weight(Packet<?> p) {
        if (p instanceof ClientboundLevelChunkWithLightPacket) return 192;
        if (p instanceof ClientboundLightUpdatePacket) return 96;
        if (p instanceof ClientboundChunksBiomesPacket b) return 1 + b.chunkBiomeData().size() * 32;
        if (p instanceof ClientboundContainerSetContentPacket c) return 1 + c.items().size();
        if (p instanceof BundlePacket<?> b) {
            if (!(b.subPackets() instanceof Collection<?>)) return CAPACITY;
            int w = 1;
            for (var child : b.subPackets()) w += weight(child);
            return w;
        }
        return 1;
    }

    private static final class History {
        // Retaining a hook id must not allocate a boxed key and a linked map node on every call.
        final Long2ObjectLinkedOpenHashMap<Entry> entries = new Long2ObjectLinkedOpenHashMap<>();
        int capacity;
        int used;

        History(int capacity) { this.capacity = capacity; }
        void add(Entry e) {
            entries.put(e.seq, e);
            used += e.weight;
            trim();
        }
        void trim() {
            while (used > capacity && entries.size() > 1) {
                Entry old = entries.removeFirst();
                used -= old.weight;
                if (old.ordinal != 0) BY_COST.remove(old.cost);
            }
        }
        void release(LuaScript owner) {
            entries.values().removeIf(e -> {
                if (e.owner != owner) return false;
                used -= e.weight;
                return true;
            });
        }
        void clear() { entries.clear(); used = 0; }
    }

    private static final History BUFFER = new History(CAPACITY), STORED = new History(2000), HOOKS = new History(512);
    private static final Set<LuaScript> WRITERS = new HashSet<>();
    private static final Map<String, Class<?>> SEEN_IN = new ConcurrentHashMap<>(), SEEN_OUT = new ConcurrentHashMap<>();
    // Legacy Create(id) resolves to the first class seen if no direction was given.
    private static final Map<String, Class<?>> FIRST_SEEN = new ConcurrentHashMap<>();
    private static final ClassValue<String> CLASS_NAMES = new ClassValue<>() {
        @Override protected String computeValue(Class<?> c) {
            String name = c.getName();
            return name.substring(name.lastIndexOf('.') + 1);
        }
    };

    static String className(Class<?> c) { return CLASS_NAMES.get(c); }
    static boolean capturing() { return recording; }

    static boolean owns(LuaScript s) {
        return CAPTURING.contains(s) || PacketHooks.owns(s) || VersionSpoof.owns(s);
    }

    private static void resize() {
        if (READERS.isEmpty()) {
            clearHistory();
            BUFFER.capacity = CAPACITY;
            return;
        }
        BUFFER.capacity = Collections.max(READERS.values());
        BUFFER.trim();
    }

    private static void clearHistory() {
        BY_COST.clear();
        BUFFER.clear();
        captured = totalCost = 0;
        generation++;
    }

    static void releaseOwnedBy(LuaScript s) {
        synchronized (LOCK) {
            CAPTURING.remove(s);
            recording = !CAPTURING.isEmpty();
            if (READERS.remove(s) != null) resize();
            if (WRITERS.remove(s)) {
                STORED.release(s);
                HOOKS.release(s);
            }
        }
    }

    // Naturally finished executions bypass ServicesApi.releaseCode.
    static void prune() {
        if (READERS.isEmpty() && WRITERS.isEmpty()) return;
        synchronized (LOCK) {
            if (READERS.keySet().removeIf(s -> !s.isRunning())) resize();
            WRITERS.removeIf(s -> {
                if (s.isRunning()) return false;
                STORED.release(s);
                HOOKS.release(s);
                return true;
            });
        }
    }

    static void clear() {
        synchronized (LOCK) {
            clearHistory();
            STORED.clear();
            HOOKS.clear();
            WRITERS.clear();
            worldEpoch++;
        }
    }

    static void disconnected() {
        synchronized (LOCK) {
            session++;
            clear();
        }
    }

    private static String key(String name, boolean out) { return (out ? "out:" : "in:") + name; }

    static void remember(Packet<?> packet, String name, boolean out) {
        var seen = out ? SEEN_OUT : SEEN_IN;
        if (seen.containsKey(name)) return;
        FIRST_SEEN.putIfAbsent(name, packet.getClass());
        seen.putIfAbsent(name, packet.getClass());
    }

    static void worldChanged() { worldEpoch++; }

    // Main-thread watermarks. Replaying a recording is explicit, but a delayed move that was
    // overtaken on the wire must not silently rewind the player. A teleport invalidates both.
    private static long invalidPosition, overtaken;
    static void positionSent() { overtaken = seq; }

    private static void replayed(Entry e) {
        // Several held moves can be released in order. Only expire those older than this replay.
        if (PacketHooks.isPositionPacket(e.packet)) overtaken = Math.max(overtaken, e.seq);
    }
    static void invalidatePositions() {
        invalidPosition = overtaken = seq;
        synchronized (LOCK) {
            HELD.values().removeIf(h -> PacketHooks.isPositionPacket(h.entry.packet));
        }
    }

    private static void checkPosition(Entry e) {
        if (e.seq <= invalidPosition && PacketHooks.isPositionPacket(e.packet))
            throw new IllegalStateException("Position expired after teleport, death, world change or Clear");
    }

    static long capture(Packet<?> packet, String name, boolean out, boolean blocked, boolean modified,
                        long bundleId, int index, Trace trace) {
        remember(packet, name, out);
        if (!recording) return 0;
        int weight = weight(packet);
        // Ordinary traffic has no history to display. Do not retain empty traces for the whole buffer.
        if (trace != null && trace.reason == null && trace.edits == null) trace = null;
        if (trace != null && trace.edits != null) {
            weight += trace.extraWeight;
            if (blocked || trace.truncated) weight += weight(trace.edits.getLast().after);
        }
        synchronized (LOCK) {
            if (!recording) return 0;
            totalCost += weight;
            Entry e = new Entry(++seq, out, name, packet, System.nanoTime() - START, blocked, modified,
                null, weight, ++captured, totalCost, bundleId, index, trace);
            BUFFER.add(e);
            BY_COST.put(e.cost, e);
            return e.seq;
        }
    }

    static long start(LuaScript owner, int budget) {
        if (budget < 1 || budget > CAPACITY) throw new IllegalArgumentException("StartCapture: budget must be 1..20000");
        synchronized (LOCK) {
            CAPTURING.add(owner);
            READERS.put(owner, budget);
            resize();
            recording = true;
            return seq;
        }
    }

    private static long floor(LuaScript owner) {
        int budget = READERS.getOrDefault(owner, CAPACITY);
        long floor = totalCost - budget;
        if (budget < BUFFER.capacity) {
            // Match History.trim for a smaller reader sharing a larger buffer. A packet that
            // straddles the boundary must go, except when it is the only remaining packet.
            var first = BY_COST.higherEntry(floor);
            if (first != null) {
                Entry e = first.getValue();
                if (e.ordinal < captured && e.cost - e.weight < floor) return e.cost;
            }
        }
        return floor;
    }

    private static Entry oldest(LuaScript owner) {
        var first = BY_COST.higherEntry(floor(owner));
        return first == null ? null : first.getValue();
    }

    private static Map<String, Object> cursor(long cost, long ordinal) {
        return Map.of("Generation", generation, "Cost", cost, "Total", ordinal);
    }

    private static Map<String, Object> stats(LuaScript owner) {
        synchronized (LOCK) {
            Entry first = oldest(owner);
            var info = new LinkedHashMap<String, Object>();
            info.put("Recording", CAPTURING.contains(owner));
            info.put("Count", first == null ? 0 : captured - first.ordinal + 1);
            info.put("Oldest", first == null ? 0 : first.seq);
            info.put("Sequence", seq);
            info.put("Generation", generation);
            info.put("Readers", READERS.size());
            info.put("Total", captured);
            info.put("Session", session);
            info.put("Time", (System.nanoTime() - START) / 1e9);
            info.put("Budget", READERS.getOrDefault(owner, CAPACITY));
            info.put("Cursor", cursor(totalCost, captured));
            return info;
        }
    }

    private static Map<String, Object> page(LuaScript owner, long gen, long cost, long ordinal, int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("GetPage: limit must be 1..1000");
        List<Entry> entries = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        synchronized (LOCK) {
            boolean reset = gen != -1 && gen != generation;
            if (reset) cost = ordinal = 0;
            if (ordinal < 0 || ordinal > captured || cost < ordinal || cost > totalCost)
                throw new IllegalArgumentException("GetPage: expected a cursor returned by GetPage or GetCaptureInfo");
            long missed = 0;
            var it = BY_COST.tailMap(Math.max(cost, floor(owner)), false).values().iterator();
            while (it.hasNext() && entries.size() < limit) {
                Entry e = it.next();
                if (entries.isEmpty()) missed = Math.max(0, e.ordinal - ordinal - 1);
                entries.add(e);
                cost = e.cost;
                ordinal = e.ordinal;
            }
            result.put("Cursor", cursor(cost, ordinal));
            result.put("HasMore", it.hasNext());
            result.put("Missed", missed);
            result.put("Reset", reset);
        }
        result.put("Packets", entries.stream().map(PacketSpy::summary).toList());
        return result;
    }

    // Packets a hook took off the wire with Hold(). They never expire, but belong to one connection and script.
    private record Held(LuaScript owner, Entry entry, java.lang.ref.WeakReference<Object> connection) {}
    private static final int MAX_HELD = 4096;
    private static final Map<Long, Held> HELD = new LinkedHashMap<>();

    /** Keep the packet a hook is looking at, with that hook's changes. The caller cancels it. */
    static void hold(LuaScript owner, long id, Map<String, Object> changes, Object connection) {
        Entry e = find(id);
        Packet<?> p = changes.isEmpty() ? e.packet : rebuild(e.packet, e.packet.getClass(), changes);
        if (p != e.packet) {
            if (e.out) PacketPredictions.validate(e.packet, p);
            validateEdit(p);
        }
        synchronized (LOCK) {
            if (HELD.values().stream().filter(h -> h.owner == owner).count() >= MAX_HELD)
                throw new IllegalStateException("Hold: this script already holds " + MAX_HELD + " packets. Send or discard some first.");
            HELD.put(id, new Held(owner, new Entry(e.seq, e.out, e.name, p, e.time, true, p != e.packet, owner, e.weight,
                e.ordinal, e.cost, 0, 0, null), new java.lang.ref.WeakReference<>(connection)));
        }
    }

    /** Send one held packet, once. False when it was already sent or discarded, or the connection it was made for is gone. */
    static boolean sendHeld(LuaScript owner, long id, Object connection, java.util.function.Consumer<Packet<?>> sender) {
        Held h = dropHeld(owner, id);
        if (h == null || connection == null || h.connection.get() != connection) return false;
        if (id <= overtaken && PacketHooks.isPositionPacket(h.entry.packet)) return false;
        sender.accept(h.entry.packet);
        replayed(h.entry);
        return true;
    }

    static Held dropHeld(LuaScript owner, long id) {
        synchronized (LOCK) {
            Held h = HELD.get(id);
            return h != null && h.owner == owner ? HELD.remove(id) : null;
        }
    }

    static void releaseHeld(LuaScript owner) {
        synchronized (LOCK) { HELD.values().removeIf(h -> owner == null || h.owner == owner); }
    }

    private static Entry lookup(long id) {
        synchronized (LOCK) {
            Held h = HELD.isEmpty() ? null : HELD.get(id);
            if (h != null) return h.entry;
            Entry e = HOOKS.entries.get(id);
            if (e == null) e = BUFFER.entries.get(id);
            if (e == null) e = STORED.entries.get(id);
            return e;
        }
    }

    // Keep the 0.6.0 diagnostic on existing calls. New inspection APIs use the guide's wording.
    private static Entry inspect(long id) {
        Entry e = lookup(id);
        if (e == null) throw new IllegalArgumentException("Packet #" + id + " expired or was cleared. Capture it again.");
        return e;
    }

    private static Entry find(long id) {
        Entry e = lookup(id);
        if (e != null) return e;
        throw new IllegalArgumentException("Packet #" + id + " is no longer kept (capture more recently or keep fewer packets)");
    }

    private static Map<String, Object> summary(Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", (double) e.seq);
        m.put("Direction", e.out ? "Outgoing" : "Incoming");
        m.put("Name", e.name);
        m.put("Class", className(e.packet.getClass()));
        m.put("Time", e.time / 1e9);
        m.put("Blocked", e.blocked);
        m.put("Modified", e.modified);
        m.put("Bundled", e.bundleIndex > 0);
        if (e.bundleId != 0) m.put("BundleId", e.bundleId);
        if (e.bundleIndex > 0) m.put("BundleIndex", e.bundleIndex);
        if (e.trace != null && e.trace.reason != null) {
            m.put("Reason", e.trace.reason);
            if (e.trace.script != null) m.put("Script", e.trace.script);
            if (e.trace.hookId != 0) m.put("HookId", e.trace.hookId);
        }
        return m;
    }

    private static List<Object> list(LuaScript owner, long from, long to, String filter, Boolean out, int limit, Boolean blocked,
                                     Boolean modified, Boolean bundled) {
        List<Entry> matches = new ArrayList<>();
        synchronized (LOCK) {
            long min = floor(owner);
            for (Entry e : BY_COST.descendingMap().values()) {
                if (e.cost <= min || e.seq <= from || matches.size() >= limit) break;
                if (e.seq > to || out != null && out != e.out || blocked != null && blocked != e.blocked
                        || modified != null && modified != e.modified || bundled != null && bundled != (e.bundleIndex > 0)) continue;
                if (!filter.isEmpty() && !e.name.contains(filter)
                        && !className(e.packet.getClass()).toLowerCase(Locale.ROOT).contains(filter)) continue;
                matches.add(e);
            }
        }
        List<Object> result = new ArrayList<>(matches.size());
        for (Entry e : matches.reversed()) result.add(summary(e));
        return result;
    }

    private static Boolean direction(String input) {
        return switch (input.trim().toLowerCase(Locale.ROOT)) {
            case "", "all", "both" -> null;
            case "in", "incoming", "received", "receive" -> false;
            case "out", "outgoing", "sent", "send" -> true;
            default -> throw new IllegalArgumentException("Unknown packet direction '" + input + "'. Use 'in' or 'out'.");
        };
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("packetSubscribe", (sc, l) -> {
            String filter = l.isNoneOrNil(2) ? "" : normalize(str(l, 2));
            Boolean out = l.isNoneOrNil(3) ? null : direction(str(l, 3));
            PacketHooks.subscribe(sc, l.toBoolean(1), filter, out);
            return NONE;
        });
        n.put("packetNext", (sc, l) -> PacketHooks.nextNotice(sc));
        n.put("packetEvents", (sc, l) -> of(PacketHooks.eventStats(sc)));
        n.put("packetRule", (sc, l) -> {
            Boolean out = direction(str(l, 1));
            String name = normalize(str(l, 2));
            if (out == null || !name.matches("[a-z0-9_./-]+"))
                throw new IllegalArgumentException("Block: expected a packet id such as 'set_health' and 'in' or 'out'");
            PacketHooks.rule(sc, out, name, l.toBoolean(3));
            return NONE;
        });
        n.put("spyStart", (sc, l) -> of((double) start(sc, l.isNoneOrNil(1) ? CAPACITY : (int) l.toNumber(1))));
        n.put("spyStop", (sc, l) -> {
            synchronized (LOCK) {
                CAPTURING.remove(sc);
                recording = !CAPTURING.isEmpty();
            }
            return NONE;
        });
        n.put("spySeq", (sc, l) -> of((double) seq));
        n.put("spyClear", (sc, l) -> { clear(); return NONE; });
        n.put("spyStats", (sc, l) -> of(stats(sc)));
        n.put("spyChanges", (sc, l) -> of(changes(inspect((long) l.toNumber(1)))));
        n.put("spyPage", (sc, l) -> of(page(sc, (long) l.toNumber(1), (long) l.toNumber(2),
            (long) l.toNumber(3), (int) l.toNumber(4))));
        n.put("spyList", (sc, l) -> of(list(sc,
            l.isNoneOrNil(1) ? 0 : (long) l.toNumber(1),
            l.isNoneOrNil(2) ? Long.MAX_VALUE : (long) l.toNumber(2),
            l.isNoneOrNil(3) ? "" : normalize(str(l, 3)),
            l.isNoneOrNil(4) ? null : direction(str(l, 4)),
            l.isNoneOrNil(5) ? 500 : (int) l.toNumber(5),
            l.isNoneOrNil(6) ? null : l.toBoolean(6),
            l.isNoneOrNil(7) ? null : l.toBoolean(7),
            l.isNoneOrNil(8) ? null : l.toBoolean(8))));
        n.put("spyKept", (sc, l) -> of(lookup((long) l.toNumber(1)) != null));
        // HookPacket:Get historically returns nil for a missing key and "?" on conversion failure.
        // Resolve just this key without allocating and copying the complete field map across JNI.
        n.put("spyHookField", (sc, l) -> {
            Packet<?> packet = inspect((long) l.toNumber(1)).packet;
            Field field = FIELD_INDEX.get(packet.getClass()).get(str(l, 2));
            if (field == null) return LuaApi.NIL;
            try {
                Object v = field.get(packet);
                // LuaApi already sends primitive values directly. Only structured data needs a view.
                if (v instanceof Number || v instanceof Boolean || v instanceof String) return of(v);
                return of(value(v, 1, new View(false)));
            } catch (Exception ex) { return of("?"); }
        });
        n.put("spyField", (sc, l) -> {
            Packet<?> packet = inspect((long) l.toNumber(1)).packet;
            Object target = fieldPath(packet, str(l, 2));
            if (l.isNoneOrNil(4)) return of(value(target, 1, new View(l.toBoolean(3))));
            return range(target, (int) l.toNumber(4), (int) l.toNumber(5));
        });
        n.put("spySize", (sc, l) -> {
            Packet<?> p = inspect((long) l.toNumber(1)).packet;
            int bytes = validateEdit(p);
            if (bytes < 0) throw new IllegalArgumentException("No public packet codec for " + className(p.getClass()));
            return of(bytes);
        });
        n.put("spyTypes", (sc, l) -> of(Catalog.list(l.isNoneOrNil(1) ? "" : normalize(str(l, 1)),
            l.isNoneOrNil(2) ? null : direction(str(l, 2)))));
        n.put("spyProtocol", (sc, l) -> of(protocolPackets(l.isNoneOrNil(1) ? "play" : normalize(str(l, 1)),
            l.isNoneOrNil(2) ? null : direction(str(l, 2)))));
        n.put("spySchema", (sc, l) -> of(schema(classFor(str(l, 1), l.isNoneOrNil(2) ? null : direction(str(l, 2))))));
        n.put("spyRules", (sc, l) -> of(PacketHooks.rules(sc)));
        n.put("spyInfo", (sc, l) -> of(summary(find((long) l.toNumber(1)))));
        n.put("spyFields", (sc, l) -> {
            Packet<?> packet = find((long) l.toNumber(1)).packet;
            return of(l.toBoolean(2) ? preview(packet) : fields(packet, 0, new View(false)));
        });
        n.put("spyExport", (sc, l) -> {
            Packet<?> packet = inspect((long) l.toNumber(1)).packet;
            var fields = fields(packet, 0, new View(true));
            // Reject incomplete/unsupported exports before copying unusable Lua.
            rebuild(null, packet.getClass(), fields);
            return of(fields);
        });
        n.put("spyText", (sc, l) -> of(String.valueOf(find((long) l.toNumber(1)).packet)));
        n.put("spyModify", (sc, l) -> {
            Entry e = find((long) l.toNumber(1));
            checkPosition(e);
            var fields = overrides(l, 2);
            Packet<?> copy = rebuild(e.packet, e.packet.getClass(), fields);
            Trace trace = new Trace();
            if (!fields.isEmpty()) trace.edit(sc, 0, e.packet, copy);
            return of((double) store(copy, e.out, sc, STORED, 0, 0, trace));
        });
        n.put("spySend", (sc, l) -> {
            Entry e = find((long) l.toNumber(1));
            checkPosition(e);
            Map<String, Object> ov = overrides(l, 2);
            Packet<?> p = ov.isEmpty() ? e.packet : rebuild(e.packet, e.packet.getClass(), ov);
            if (e.out) {
                send(p, sc);
                replayed(e);
            } else process(p);
            return NONE;
        });
        // spyHold(id, changes?) keeps a packet for later. spyHeld(id, send) sends it once or forgets it.
        n.put("spyHold", (sc, l) -> { hold(sc, (long) l.toNumber(1), overrides(l, 2), activePlay()); return NONE; });
        n.put("spyHeld", (sc, l) -> {
            long id = (long) l.toNumber(1);
            return of(l.toBoolean(2) ? sendHeld(sc, id, activePlay(), p -> { if (p.type().flow() == PacketFlow.SERVERBOUND) send(p, sc); else process(p); }) : dropHeld(sc, id) != null);
        });
        n.put("spyEpoch", (sc, l) -> of(worldEpoch));
        n.put("spySeriesCheck", (sc, l) -> {
            Entry e = inspect((long) l.toNumber(1));
            if (e.out) throw new IllegalArgumentException("ReplaySeries only accepts incoming packets");
            checkLocalPacket(e.packet, "ReplaySeries");
            replayTarget(e.packet);
            return NONE;
        });
        n.put("spyProcess", (sc, l) -> {
            Entry e = find((long) l.toNumber(1));
            if (e.out) throw new IllegalArgumentException("Process expects an incoming packet. Use Resend for outgoing packets.");
            process(e.packet);
            return NONE;
        });
        n.put("spyCreate", (sc, l) -> {
            Boolean requested = l.isNoneOrNil(3) ? null : direction(str(l, 3));
            Class<?> c = classFor(str(l, 1), requested);
            Packet<?> p = rebuild(null, c, overrides(l, 2));
            boolean out = p.type().flow() == PacketFlow.SERVERBOUND;
            if (requested != null && requested != out) throw new IllegalArgumentException(className(c)
                + " is " + (out ? "outgoing" : "incoming") + ". Check the direction.");
            return of((double) store(p, out, sc, STORED, 0, 0, null));
        });
        n.put("spyClasses", (sc, l) -> {
            List<String> out = new ArrayList<>();
            SEEN_IN.forEach((k, v) -> out.add(k + "=" + className(v)));
            SEEN_OUT.forEach((k, v) -> out.add(k + "=" + className(v)));
            Collections.sort(out);
            return of(out);
        });
        n.put("spyFieldTypes", (sc, l) -> {
            Class<?> c = classFor(str(l, 1), l.isNoneOrNil(2) ? null : direction(str(l, 2)));
            Map<String, Object> m = new LinkedHashMap<>();
            for (Field f : allFields(c)) m.put(f.getName(), f.getType().getSimpleName());
            return of(m);
        });
    }

    static long keep(Packet<?> p, boolean out, LuaScript owner, long parent, int index) {
        return store(p, out, owner, HOOKS, parent, index, null);
    }

    private static long store(Packet<?> p, boolean out, LuaScript owner, History history, long parent, int index, Trace trace) {
        String name = PacketHooks.name(p);
        int weight = weight(p);
        synchronized (LOCK) {
            WRITERS.add(owner);
            history.add(new Entry(++seq, out, name, p, System.nanoTime() - START, false, trace != null && trace.edits != null,
                owner, weight + (trace == null ? 0 : trace.extraWeight), 0, 0, parent, index, trace));
            return seq;
        }
    }

    // Check an edited vanilla packet before Netty sees it. A codec error there would close the connection.
    // Use the packet codec, never the channel pipeline. Unchanged traffic does no reflection or encoding.
    @SuppressWarnings({"unchecked", "rawtypes"})
    static int validateEdit(Packet<?> packet) {
        if (packet instanceof BundlePacket<?> bundle) {
            int size = 0;
            for (var child : bundle.subPackets()) {
                int bytes = validateEdit(child);
                size = bytes < 0 || size < 0 ? -1 : Math.addExact(size, bytes);
            }
            return size;
        }
        Field field;
        try { field = packet.getClass().getField("STREAM_CODEC"); }
        catch (NoSuchFieldException e) { return -1; }
        Object value;
        try { value = field.get(null); }
        catch (IllegalAccessException e) { throw new IllegalArgumentException("Cannot access codec for " + className(packet.getClass()), e); }
        if (!(value instanceof net.minecraft.network.codec.StreamCodec codec)) return -1;
        var bytes = io.netty.buffer.Unpooled.buffer(128, 8 * 1024 * 1024);
        try {
            net.minecraft.network.FriendlyByteBuf buf;
            if (raw(argument(field.getGenericType(), 0)) == net.minecraft.network.RegistryFriendlyByteBuf.class) {
                var mc = Minecraft.getInstance();
                if (mc == null || mc.getConnection() == null) throw new IllegalStateException("No active registry for " + className(packet.getClass()));
                buf = new net.minecraft.network.RegistryFriendlyByteBuf(bytes, mc.getConnection().registryAccess());
            } else buf = new net.minecraft.network.FriendlyByteBuf(bytes);
            codec.encode(buf, packet);
            return bytes.readableBytes();
        } finally { bytes.release(); }
    }

    // A bundle is a container, never a way to include an otherwise rejected control packet.
    static void checkLocalPacket(Packet<?> p, String action) {
        String name = PacketHooks.name(p);
        if (!PacketHookApi.canHook(p, name) || Catalog.OTHER_PHASES.contains(p.getClass()))
            throw new IllegalArgumentException(action + " cannot use control packet " + name);
        if (p instanceof BundlePacket<?> bundle) {
            for (var child : bundle.subPackets()) {
                if (child instanceof BundlePacket<?>) throw new IllegalArgumentException(action + " cannot nest bundles");
                checkLocalPacket(child, action);
            }
        }
    }

    private static ClientPacketListener activePlay() {
        var mc = Minecraft.getInstance();
        if (mc == null) return null;
        var play = mc.getConnection();
        if (play == null || play.getConnection().getPacketListener() != play || !play.isAcceptingMessages()) return null;
        return play;
    }

    private static ClientPacketListener replayTarget(Packet<?> p) {
        if (Catalog.OTHER_PHASES.contains(p.getClass()) || p instanceof BundleDelimiterPacket<?>)
            throw new IllegalArgumentException(className(p.getClass()) + " cannot be replayed as a play packet");
        var play = activePlay();
        if (play == null) {
            var mc = Minecraft.getInstance();
            if (mc == null || mc.getConnection() == null) throw new IllegalStateException("Not connected to a server");
            throw new IllegalStateException("Not connected to an active play session");
        }
        return play;
    }

    private static void send(Packet<?> p, LuaScript owner) {
        replayTarget(p);
        validateEdit(p);
        if (PacketHooks.isPositionPacket(p)) PacketHooks.sendMove(p, owner);
        else sendRaw(PacketPredictions.replay(p));
    }

    static void sendRaw(Packet<?> p) {
        var c = activePlay();
        if (c == null) { PacketHooks.stale(p); return; }
        boolean prev = RAW.get();
        RAW.set(true);
        try { c.send(p); } finally { RAW.set(prev); }
    }

    static void process(Packet<?> p) {
        if (p.type().flow() != PacketFlow.CLIENTBOUND) throw new IllegalArgumentException("Expected an incoming packet");
        PacketHookApi.apply(replayTarget(p), p);
    }

    private static Map<String, Object> overrides(party.iroiro.luajava.Lua l, int i) {
        return l.isNoneOrNil(i) ? Map.of() : decode(str(l, i));
    }

    private static Map<String, Object> decode(String json) {
        if (json.equals("[]") || json.equals("{}")) return Map.of();
        if (!json.startsWith("{")) throw new IllegalArgumentException("Expected a table of named packet fields");
        return GSON.fromJson(json, OBJECT);
    }

    static Packet<?> rebuildJson(Packet<?> p, String json) {
        var fields = decode(json);
        return fields.isEmpty() ? p : rebuild(p, p.getClass(), fields);
    }

    private static String normalize(String name) {
        String s = name.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    // Use the protocol's own generic declarations, including nested move classes and names
    // shared by both directions. No guessing a Java class name from a packet id.
    private static final class Catalog {
        static final Map<String, Class<?>> TYPES = new LinkedHashMap<>();
        static final Map<Class<?>, PacketType<?>> PACKETS = new LinkedHashMap<>();
        static final Set<Class<?>> OTHER_PHASES = new HashSet<>();
        static {
            for (Class<?> table : List.of(GamePacketTypes.class, CommonPacketTypes.class, CookiePacketTypes.class,
                    PingPacketTypes.class, ConfigurationPacketTypes.class, HandshakePacketTypes.class,
                    LoginPacketTypes.class, StatusPacketTypes.class)) {
                for (Field f : table.getFields()) {
                    if (f.getType() != PacketType.class || !(f.getGenericType() instanceof ParameterizedType type)
                            || !Packet.class.isAssignableFrom(raw(type.getActualTypeArguments()[0]))) continue;
                    Class<?> c = raw(type.getActualTypeArguments()[0]);
                    try {
                        PacketType<?> packet = (PacketType<?>) f.get(null);
                        PACKETS.put(c, packet);
                        if (table == ConfigurationPacketTypes.class || table == HandshakePacketTypes.class
                                || table == LoginPacketTypes.class || table == StatusPacketTypes.class) OTHER_PHASES.add(c);
                        // Preserve the play mapping on collisions such as the two disconnect classes.
                        TYPES.putIfAbsent(key(packet.id().getPath(), packet.flow() == PacketFlow.SERVERBOUND), c);
                        TYPES.put(normalize(className(c)), c);
                    } catch (IllegalAccessException ignored) {}
                }
            }
        }
        static List<Map<String, Object>> list(String filter, Boolean outgoing) {
            List<Map<String, Object>> result = new ArrayList<>();
            PACKETS.forEach((cls, type) -> {
                boolean out = type.flow() == PacketFlow.SERVERBOUND;
                if (outgoing != null && out != outgoing) return;
                String name = type.id().getPath(), javaName = className(cls);
                if (!name.contains(filter) && !normalize(javaName).contains(filter)) return;
                String pkg = cls.getPackageName();
                result.add(Map.of("Name", name, "Class", javaName, "Direction", out ? "out" : "in",
                    "Group", pkg.substring(pkg.lastIndexOf('.') + 1)));
            });
            result.sort(java.util.Comparator.comparing((Map<String, Object> m) -> (String) m.get("Name"))
                .thenComparing(m -> (String) m.get("Class")));
            return result;
        }
    }

    // Only the protocol templates know the wire indexes. Common packet classes can have different
    // indexes in different phases. A logical bundle has no wire index of its own.
    private static List<Map<String, Object>> protocolPackets(String phase, Boolean outgoing) {
        List<ProtocolInfo.DetailsProvider> templates = switch (phase) {
            case "play" -> List.of(GameProtocols.CLIENTBOUND_TEMPLATE, GameProtocols.SERVERBOUND_TEMPLATE);
            case "configuration" -> List.of(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, ConfigurationProtocols.SERVERBOUND_TEMPLATE);
            case "login" -> List.of(LoginProtocols.CLIENTBOUND_TEMPLATE, LoginProtocols.SERVERBOUND_TEMPLATE);
            case "status" -> List.of(StatusProtocols.CLIENTBOUND_TEMPLATE, StatusProtocols.SERVERBOUND_TEMPLATE);
            case "handshake", "handshaking" -> List.of(HandshakeProtocols.SERVERBOUND_TEMPLATE);
            default -> throw new IllegalArgumentException("Unknown phase '" + phase + "'. Expected handshake, status, login, configuration or play.");
        };
        List<Map<String, Object>> result = new ArrayList<>();
        for (var template : templates) {
            var details = template.details();
            boolean out = details.flow() == PacketFlow.SERVERBOUND;
            if (outgoing != null && out != outgoing) continue;
            details.listPackets((packet, index) -> result.add(Map.of("Name", packet.id().getPath(),
                "WireId", index, "Direction", out ? "out" : "in", "Phase", details.id().id())));
        }
        return result;
    }

    static Class<?> classFor(String input, Boolean out) {
        String name = normalize(input);
        Class<?> c = out == null ? FIRST_SEEN.get(name) : null;
        if (c == null) c = Catalog.TYPES.get(name);
        if (c == null) {
            String outgoing = key(name, true), incoming = key(name, false);
            Class<?> server = SEEN_OUT.getOrDefault(name, Catalog.TYPES.get(outgoing));
            Class<?> client = SEEN_IN.getOrDefault(name, Catalog.TYPES.get(incoming));
            if (out == null && server != null && client != null)
                throw new IllegalArgumentException("Ambiguous packet '" + input + "'. Specify 'out' (" + className(server)
                    + ") or 'in' (" + className(client) + ").");
            c = out == null ? (server == null ? client : server) : out ? server : client;
        }
        if (c == null) {
            for (var seen : List.of(SEEN_OUT, SEEN_IN)) {
                for (Class<?> known : seen.values()) {
                    if (className(known).equalsIgnoreCase(name)) { c = known; break; }
                }
                if (c != null) break;
            }
        }
        if (c == null && input.matches("[A-Za-z0-9_$]+")) {
            for (String pkg : List.of("game", "common", "ping", "status", "login", "configuration", "cookie", "handshake")) {
                try {
                    c = Class.forName("net.minecraft.network.protocol." + pkg + "." + input, false, PacketSpy.class.getClassLoader());
                    break;
                } catch (ClassNotFoundException ignored) {}
            }
        }
        if (c == null || !Packet.class.isAssignableFrom(c) || Modifier.isAbstract(c.getModifiers())) {
            if (out == null) throw new IllegalArgumentException("Unknown packet: " + input
                + " (use a name seen in the spy, e.g. move_player_pos, or a class like ServerboundSetCarriedItemPacket)");
            throw new IllegalArgumentException("Unknown packet: " + input
                + ". Check the direction or use a class from GetPacketTypes(), e.g. ServerboundSetCarriedItemPacket.");
        }
        return c;
    }

    static boolean otherPhase(Class<?> type) { return Catalog.OTHER_PHASES.contains(type); }

    // Shared entry points for the hook, Java service and offline protocol checks.
    static List<Field> allFields(Class<?> type) { return PacketFields.allFields(type); }
    static Object toLua(Object value, int depth) { return PacketFields.toLua(value, depth); }

    static <T> T rebuild(Object source, Class<?> type, Map<String, Object> overrides) {
        return PacketEdits.rebuild(source, type, overrides);
    }
}
