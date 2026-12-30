package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;

import java.util.Map;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * HookService.HookPacket: a Lua function sees a packet before it goes out (or before the game handles it) and can
 * let it through, change its fields or drop it. Runs synchronously on the game thread:
 * outgoing packets are hooked where the client sends them; incoming ones are taken off the network thread and
 * handled on the game thread right after the hook, in the same order as the game would.
 */
final class PacketHookApi {
    private PacketHookApi() {}

    private record Hook(LuaScript owner, int id, boolean out, boolean in, String filter, Object[] args) {
        Hook(LuaScript owner, int id, boolean out, boolean in, String filter) {
            this(owner, id, out, in, filter, new Object[]{id, null, null, null});
        }

        // Game thread only. callSync pushes all arguments before invoking Lua, rejects reentry,
        // and never retains the array. Only scalar metadata goes here, never a packet or a world.
        Object dispatch(long packetId, boolean outgoing, String name) {
            args[1] = packetId;
            args[2] = outgoing;
            args[3] = name;
            return owner.callSync("packet", args);
        }

        boolean matches(boolean outgoing, String name, String cls) {
            if (outgoing ? !out : !in) return false;
            return match(filter, name, cls);
        }
    }

    // Dispatch every handler in registration order. Netty only needs distinct filters, not owners.
    private static Hook[] hooks = new Hook[0];
    private record Routes(String[] in, String[] out, boolean bundle) {}
    private static volatile Routes routes = new Routes(new String[0], new String[0], false);

    private static boolean match(String filter, String name, String cls) {
        return filter.isEmpty() || name.equals(filter) || cls.equalsIgnoreCase(filter) || name.contains(filter);
    }

    private static void publish(Hook[] next) {
        var in = new java.util.LinkedHashSet<String>();
        var out = new java.util.LinkedHashSet<String>();
        boolean bundle = false;
        for (Hook h : next) {
            if (h.in) in.add(h.filter);
            if (h.out) out.add(h.filter);
            if (envelope(h)) bundle = true;
        }
        hooks = next;
        routes = new Routes(in.toArray(String[]::new), out.toArray(String[]::new), bundle);
    }

    private static void removeHooks(LuaScript owner, Integer id) {
        if (hooks.length == 0) return;
        var next = java.util.Arrays.stream(hooks)
            .filter(h -> owner != null && (owner != h.owner || id != null && h.id != id)).toArray(Hook[]::new);
        if (next.length != hooks.length) publish(next);
    }

    // These are protocol transitions or network-thread control packets. Do not delay them for Lua.
    private static final java.util.Set<String> NOT_IN = java.util.Set.of("bundle_delimiter", "keep_alive", "ping",
        "disconnect", "login", "start_configuration", "chunk_batch_start", "chunk_batch_finished", "pong_response", "store_cookie", "transfer");

    static boolean owns(LuaScript s) { for (Hook h : hooks) if (h.owner == s) return true; return false; }

    static void releaseOwnedBy(LuaScript s) { removeHooks(s, null); }

    static void register(Map<String, LuaApi.Native> n) {
        // hookPacket(id, direction "out"|"in"|"both", filter): starts calling the script's hook #id for matching packets.
        n.put("hookPacket", (sc, l) -> {
            int id = (int) l.toNumber(1);
            String dir = l.isNoneOrNil(2) ? "both" : str(l, 2).toLowerCase(java.util.Locale.ROOT);
            String filter = l.isNoneOrNil(3) ? "" : str(l, 3).toLowerCase(java.util.Locale.ROOT).replace("minecraft:", "");
            Hook[] next = java.util.Arrays.copyOf(hooks, hooks.length + 1);
            next[next.length - 1] = new Hook(sc, id, !dir.startsWith("in"), !dir.startsWith("out"), filter);
            publish(next);
            return NONE;
        });
        n.put("unhookPacket", (sc, l) -> {
            int id = (int) l.toNumber(1);
            removeHooks(sc, id);
            return NONE;
        });
        n.put("hookCount", (sc, l) -> {
            int c = 0;
            for (Hook h : hooks) if (h.owner == sc) c++;
            return of((double) c);
        });
    }

    private static boolean onGameThread() { return Minecraft.getInstance().isSameThread(); }

    // Existing wildcard hooks see the individual children only. Envelopes require an explicit filter.
    private static boolean envelope(Hook h) {
        return h.in && (h.filter.equals("bundle") || h.filter.equals("clientboundbundlepacket"));
    }

    static boolean bundleHook() { return routes.bundle; }

    // Game thread only. A synchronous callback already in progress returns SYNC_BUSY.
    static Packet<?> outgoing(Packet<?> p, PacketSpy.Trace trace) {
        if ((hooks.length == 0 && !Events.active()) || !onGameThread()) return p;
        if (Events.outgoingPacket(p)) {
            if (trace != null) trace.cancel("EventService", null, 0);
            return null;
        }
        if (hooks.length == 0) return p;
        return run(p, true, 0, 0, trace);
    }

    static boolean canHook(Packet<?> p, String name) {
        return !p.isTerminal() && !NOT_IN.contains(name);
    }

    static boolean interested(Packet<?> p, String name, boolean outgoing) {
        String[] filters = outgoing ? routes.out : routes.in;
        if (filters.length > 0) {
            String cls = PacketSpy.className(p.getClass());
            for (String filter : filters) if (match(filter, name, cls)) return true;
        }
        return Events.interested(p);
    }

    /**
     * Use the same FIFO as ordinary play packets. Minecraft.execute has a different queue and can
     * deliver a hooked update before the spawn it refers to. Bundle children run inline in that FIFO.
     */
    record Incoming(Packet<?> packet, long parent, int index) implements Packet<ClientGamePacketListener> {
        @Override @SuppressWarnings({"unchecked", "rawtypes"})
        public PacketType<? extends Packet<ClientGamePacketListener>> type() { return (PacketType) packet.type(); }
        @Override public boolean isSkippable() { return packet.isSkippable(); }

        @Override
        public void handle(ClientGamePacketListener listener) {
            Minecraft mc = Minecraft.getInstance();
            PacketUtils.ensureRunningOnSameThread(this, listener, mc.packetProcessor());
            // During join and respawn mc.player (and therefore mc.getConnection()) can still be null.
            if (!(listener instanceof ClientPacketListener play) || play.getConnection().getPacketListener() != play
                    || !listener.shouldHandleMessage(packet)) {
                PacketHooks.stale(packet);
                return;
            }
            Packet<?> result;
            try {
                result = PacketHooks.handleIncoming(packet, parent, index);
            } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
                PacketHooks.failed(packet, e);
                result = packet;
            }
            if (result == null) return;
            if (play.getConnection().getPacketListener() != play || !listener.shouldHandleMessage(result)) {
                PacketHooks.stale(result);
                return;
            }
            // Never retry a partially applied packet. Vanilla retains its own error policy for originals.
            if (result == packet || packet instanceof ClientboundBundlePacket) {
                apply(play, result);
            } else {
                try { apply(play, result); }
                catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
                    LuaLog.error("HookPacket", "Game rejected edited " + PacketHooks.name(result) + ": " + e);
                }
            }
        }
    }

    private static String dimension(ClientPacketListener play) {
        return play.getLevel() == null ? "" : play.getLevel().dimension().identifier().toString();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static void apply(ClientPacketListener play, Packet<?> packet) {
        if (packet instanceof ClientboundRespawnPacket) {
            String before = dimension(play);
            PacketHooks.worldChanged();
            ((Packet) packet).handle(play);
            ScriptManager.broadcast("packetrespawn", before, dimension(play));
        } else {
            ((Packet) packet).handle(play);
        }
    }

    static Packet<?> incoming(Packet<?> p, long parent, int index, PacketSpy.Trace trace) {
        Packet<?> q = hooks.length == 0 ? p : run(p, false, parent, index, trace);
        if (q != null && Events.incomingPacket(q)) {
            if (trace != null) trace.cancel("EventService", null, 0);
            return null;
        }
        return q;
    }

    private static Packet<?> run(Packet<?> p, boolean out, long parent, int index, PacketSpy.Trace trace) {
        String name = PacketHooks.name(p);
        String cls = PacketSpy.className(p.getClass());
        for (Hook h : hooks) {
            if (p instanceof ClientboundBundlePacket && !envelope(h)) continue;
            if (!h.matches(out, name, cls)) continue;
            if (!h.owner.isRunning()) continue;
            try {
                long id = PacketSpy.keep(p, out, h.owner, parent, index);
                Object r = index == 0
                    ? h.dispatch(id, out, name)
                    : h.owner.callSync("packet", h.id, id, out, name, true,
                        parent == 0 ? null : parent, index);
                if (r == LuaScript.SYNC_BUSY) { PacketHooks.hookBusy(h.owner); continue; }
                if (Boolean.FALSE.equals(r)) {
                    if (trace != null) trace.cancel("HookPacket", h.owner, h.id);
                    return null;
                }
                if (r instanceof String json && !json.isEmpty() && !json.equals("{}")) {
                    Packet<?> edit = PacketSpy.rebuildJson(p, json);
                    if (edit != p) {
                        if (edit instanceof ClientboundBundlePacket) PacketSpy.checkLocalPacket(edit, "HookPacket");
                        if (out) PacketPredictions.validate(p, edit);
                        PacketSpy.validateEdit(edit);
                        if (trace != null) trace.edit(h.owner, h.id, p, edit);
                    }
                    p = edit;
                }
            } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
                LuaLog.error(h.owner.name, "HookPacket: ignored edit to " + name + ": " + e);
            }
        }
        return p;
    }
}
