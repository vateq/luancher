package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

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

    private record Hook(LuaScript owner, int id, boolean out, boolean in, String filter) {
        boolean matches(boolean outgoing, String name, String cls) {
            if (outgoing ? !out : !in) return false;
            return filter.isEmpty() || name.equals(filter) || cls.equalsIgnoreCase(filter) || name.contains(filter);
        }
    }

    private static final List<Hook> HOOKS = new CopyOnWriteArrayList<>();
    /** Incoming packets that are always handled on the network thread or carry other packets: never hooked. */
    private static final java.util.Set<String> NOT_IN = java.util.Set.of("bundle", "bundle_delimiter", "keep_alive", "ping",
        "disconnect", "login", "start_configuration");

    static boolean owns(LuaScript s) { for (Hook h : HOOKS) if (h.owner == s) return true; return false; }

    static void releaseOwnedBy(LuaScript s) { HOOKS.removeIf(h -> s == null || h.owner == s); }

    static void register(Map<String, LuaApi.Native> n) {
        // hookPacket(id, direction "out"|"in"|"both", filter): starts calling the script's hook #id for matching packets.
        n.put("hookPacket", (sc, l) -> {
            int id = (int) l.toNumber(1);
            String dir = l.isNoneOrNil(2) ? "both" : str(l, 2).toLowerCase();
            String filter = l.isNoneOrNil(3) ? "" : str(l, 3).toLowerCase().replace("minecraft:", "");
            HOOKS.add(new Hook(sc, id, !dir.startsWith("in"), !dir.startsWith("out"), filter));
            return NONE;
        });
        n.put("unhookPacket", (sc, l) -> {
            int id = (int) l.toNumber(1);
            HOOKS.removeIf(h -> h.owner == sc && h.id == id);
            return NONE;
        });
        n.put("hookCount", (sc, l) -> {
            int c = 0;
            for (Hook h : HOOKS) if (h.owner == sc) c++;
            return of((double) c);
        });
    }

    private static boolean onGameThread() { return Minecraft.getInstance().isSameThread(); }

    /**
     * Outgoing packet (game thread). Returns null to drop it, the packet itself to let it go, or a changed copy.
     * Packets sent by a hook's own script while that script runs are not hooked (no hook loops).
     */
    static Packet<?> outgoing(Packet<?> p) {
        if ((HOOKS.isEmpty() && !Events.active()) || !onGameThread()) return p;
        if (Events.outgoingPacket(p)) return null;
        if (HOOKS.isEmpty()) return p;
        return run(p, true);
    }

    /** Incoming packet (network thread). True = taken over: it is handled on the game thread after the hooks. */
    static boolean incoming(Packet<?> p) {
        boolean event = Events.wantsIncoming(p);
        if (HOOKS.isEmpty() && !event) return false;
        String name = PacketHooks.name(p);
        if (NOT_IN.contains(name)) return false;
        String cls = PacketSpy.className(p.getClass());
        if (!cls.startsWith("Clientbound")) return false;
        boolean any = event;
        for (Hook h : HOOKS) if (h.matches(false, name, cls)) { any = true; break; }
        if (!any) return false;
        Minecraft mc = Minecraft.getInstance();
        var listener = mc.getConnection();
        if (listener == null || listener.getConnection().getPacketListener() != listener) return false;  // not in play yet
        mc.execute(() -> {
            if (mc.getConnection() != listener) return;
            Packet<?> q = HOOKS.isEmpty() ? p : run(p, false);
            if (q != null && Events.incomingPacket(q)) q = null;
            if (q != null) {
                try { PacketSpy.process(q); }
                catch (Throwable t) { LuaLog.error("HookService", "The game could not handle " + name + ": " + t); }
            }
        });
        return true;
    }

    private static Packet<?> run(Packet<?> p, boolean out) {
        String name = PacketHooks.name(p);
        String cls = PacketSpy.className(p.getClass());
        for (Hook h : HOOKS) {
            if (!h.matches(out, name, cls)) continue;
            if (!h.owner.isRunning()) { HOOKS.remove(h); continue; }
            long id = PacketSpy.keep(p, out);
            Object r = h.owner.callSync("packet", (double) h.id, (double) id, out ? "out" : "in", name);
            if (r == LuaScript.SYNC_BUSY || r == null) continue;
            if (Boolean.FALSE.equals(r)) return null;
            if (r instanceof String json && !json.isEmpty() && !json.equals("{}")) {
                try { p = PacketSpy.rebuildJson(p, json); }
                catch (Throwable t) { LuaLog.error(h.owner.name, "HookPacket: could not change " + name + ": " + t.getMessage()); }
            }
        }
        return p;
    }
}
