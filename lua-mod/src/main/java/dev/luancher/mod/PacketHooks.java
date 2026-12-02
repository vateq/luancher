package dev.luancher.mod;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Packet observation and blocking for PacketService. Incoming packets arrive on the network thread. */
public final class PacketHooks {
    private PacketHooks() {}

    static final Set<String> BLOCK_OUT = ConcurrentHashMap.newKeySet();
    static final Set<String> BLOCK_IN = ConcurrentHashMap.newKeySet();
    static volatile boolean listening;
    static final Set<LuaScript> LISTENERS = new java.util.HashSet<>();
    static final java.util.Map<String, LuaScript> OWNERS = new java.util.HashMap<>();
    private static final ConcurrentLinkedQueue<String[]> EVENTS = new ConcurrentLinkedQueue<>();
    private static final java.util.concurrent.atomic.AtomicInteger QUEUED = new java.util.concurrent.atomic.AtomicInteger();

    public static String name(Packet<?> p) {
        try { return p.type().id().getPath(); } catch (Throwable t) { return p.getClass().getSimpleName(); }
    }

    public static boolean onOutgoing(Packet<?> p) {
        ChatMessages.onOutgoing(p);
        boolean raw = PacketSpy.RAW.get();
        String n = name(p);
        boolean blocked = !raw && BLOCK_OUT.contains(n);
        if (!raw && !blocked && p instanceof ServerboundAttackPacket && PlayerMods.criticals() && crit(p)) blocked = true;
        if (!raw && !blocked) {
            // HookService.HookPacket: drop it, or send the changed copy instead of it.
            Packet<?> q = PacketHookApi.outgoing(p);
            if (q == null) blocked = true;
            else if (q != p) {
                PacketSpy.capture(p, true, true);
                PacketSpy.sendRaw(q);
                if (q instanceof ServerboundMovePlayerPacket mq && mq.hasPosition()) posThisTick = true;
                return true;
            }
        }
        if (!blocked && p instanceof ServerboundMovePlayerPacket mp && mp.hasPosition()) posThisTick = true;
        PacketSpy.capture(p, true, blocked);
        if (listening) record("sent", n, blocked);
        return blocked;
    }

    public static boolean onIncoming(Packet<?> p) {
        ChatMessages.onIncoming(p);
        String n = name(p);
        Events.seen(p);
        boolean blocked = BLOCK_IN.contains(n);
        PacketSpy.capture(p, false, blocked);
        if (listening) record("received", n, blocked);
        if (!blocked && PacketHookApi.incoming(p)) return true;   // handled on the game thread after the hooks
        return blocked;
    }

    // ------------------------------------------------------------------ one position packet per tick
    // Minecraft 26.3 kicks a player who sends two position packets in one tick ("Invalid move player packet").
    // Extra position packets (resends, criticals) therefore take the place of the client's next move packet.

    private record Move(Packet<?> packet, Packet<?> after) {}
    private static final java.util.ArrayDeque<Move> MOVES = new java.util.ArrayDeque<>();
    private static final java.util.ArrayList<Packet<?>> AFTER = new java.util.ArrayList<>();
    static volatile boolean posThisTick;

    /** Start of a client tick. */
    public static void beforeTick() {
        posThisTick = false;
    }


    /** Sends a position packet now if this tick has none yet, otherwise in place of the next move packet. */
    static void sendMove(Packet<?> p, Packet<?> after) {
        if (!posThisTick && MOVES.isEmpty()) {
            PacketSpy.sendRaw(p);
            if (after != null) PacketSpy.sendRaw(after);
        } else MOVES.add(new Move(p, after));
    }

    static boolean isPositionPacket(Packet<?> p) { return p instanceof ServerboundMovePlayerPacket mp && mp.hasPosition(); }

    /**
     * Packet criticals: the server sees a crit when the player is falling (not on the ground) at the hit.
     * Only one position packet may go per tick, so the hit waits two ticks: one move 0.0625 up, one a bit lower
     * (falling, not on the ground), then the attack. Sprinting stops crits, so it is stopped around the hit.
     */
    private static boolean crit(Packet<?> attack) {
        var pl = net.minecraft.client.Minecraft.getInstance().player;
        if (pl == null || !pl.onGround() || pl.isInWater() || pl.isInLava() || pl.onClimbable() || pl.isPassenger() || pl.getAbilities().flying) return false;
        if (!MOVES.isEmpty()) return false;
        double x = pl.getX(), y = pl.getY(), z = pl.getZ();
        boolean hc = pl.horizontalCollision;
        if (pl.isSprinting()) {
            PacketSpy.sendRaw(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(pl,
                net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
            resprint = true;
        }
        MOVES.add(new Move(new ServerboundMovePlayerPacket.Pos(x, y + 0.0625, z, false, hc), null));
        MOVES.add(new Move(new ServerboundMovePlayerPacket.Pos(x, y + 0.01, z, false, hc), attack));
        if (!posThisTick) { Move m = MOVES.poll(); PacketSpy.sendRaw(m.packet()); }
        return true;
    }

    /** Sprinting is turned back on after the attack. */
    static boolean resprint;

    /** End of a client tick (before scripts run). */
    static void afterTick() {
        if (!posThisTick && !MOVES.isEmpty()) {
            Move m = MOVES.poll();
            PacketSpy.sendRaw(m.packet());
            if (m.after() != null) AFTER.add(m.after());
        }
        for (Packet<?> a : AFTER) PacketSpy.sendRaw(a);
        boolean attacked = !AFTER.isEmpty();
        AFTER.clear();
        if (resprint && attacked && MOVES.isEmpty()) {
            resprint = false;
            var pl = net.minecraft.client.Minecraft.getInstance().player;
            if (pl != null && pl.isSprinting()) PacketSpy.sendRaw(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(pl,
                net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_SPRINTING));
        }
    }

    static void resetMoves() { MOVES.clear(); AFTER.clear(); resprint = false; }

    /** How far the player went down since the server last saw it on the ground (from the packets we send). */
    private static double descent;
    private static double lastY = Double.NaN;

    /**
     * Packet changes for the client's own move packets. A queued position packet takes its place. NoFall: once the
     * sent positions went down more than 2.5 blocks without touching the ground, the next move packet says
     * "on ground", so the server never builds up fall damage. This works in every fly mode, because it looks at
     * the packets and not at the client's fall distance.
     */
    public static Packet<?> modifyOutgoing(Packet<?> p) {
        if (!(p instanceof ServerboundMovePlayerPacket mp) || PacketSpy.RAW.get()) return p;
        var pl = net.minecraft.client.Minecraft.getInstance().player;
        if (pl == null) return p;
        if (!MOVES.isEmpty() && !posThisTick) {
            Move m = MOVES.poll();
            if (m.after() != null) AFTER.add(m.after());
            if (m.packet() instanceof ServerboundMovePlayerPacket q && q.hasPosition()) lastY = q.getY(lastY);
            return m.packet();
        }
        if (mp.hasPosition() && posThisTick) {
            // A position already went this tick: keep only the rotation / ground state.
            mp = mp.hasRotation() ? new ServerboundMovePlayerPacket.Rot(mp.getYRot(0), mp.getXRot(0), mp.isOnGround(), mp.horizontalCollision())
                : new ServerboundMovePlayerPacket.StatusOnly(mp.isOnGround(), mp.horizontalCollision());
            p = mp;
        }
        if (mp.hasPosition()) {
            double y = mp.getY(lastY);
            if (!Double.isNaN(lastY) && y < lastY) descent += lastY - y;
            lastY = y;
        }
        if (mp.isOnGround()) { descent = 0; return p; }
        if (!PlayerMods.noFall() || pl.isFallFlying() || descent < 2.5) return p;
        descent = 0;
        boolean hc = mp.horizontalCollision();
        if (mp.hasPosition() && mp.hasRotation())
            return new ServerboundMovePlayerPacket.PosRot(mp.getX(0), mp.getY(0), mp.getZ(0), mp.getYRot(0), mp.getXRot(0), true, hc);
        if (mp.hasPosition()) return new ServerboundMovePlayerPacket.Pos(mp.getX(0), mp.getY(0), mp.getZ(0), true, hc);
        if (mp.hasRotation()) return new ServerboundMovePlayerPacket.Rot(mp.getYRot(0), mp.getXRot(0), true, hc);
        return new ServerboundMovePlayerPacket.StatusOnly(true, hc);
    }

    private static void record(String dir, String name, boolean blocked) {
        if (!listening || QUEUED.get() > 2000) return;
        EVENTS.add(new String[]{dir, name, blocked ? "1" : "0"});
        QUEUED.incrementAndGet();
    }

    static void drain() {
        String[] e;
        while ((e = EVENTS.poll()) != null) {
            QUEUED.decrementAndGet();
            for (LuaScript s : LISTENERS) s.queue("packet", e[0], e[1], e[2].equals("1"));
        }
    }

    static void releaseListeners(LuaScript s) {
        LISTENERS.remove(s);
        listening = !LISTENERS.isEmpty();
    }

    /** Packet blocks are a change to the game: they stay until Unblock or "Reset game". */
    static void clearBlocks() {
        OWNERS.clear();
        BLOCK_OUT.clear();
        BLOCK_IN.clear();
    }

    static void reset() {
        LISTENERS.clear();
        OWNERS.clear();
        BLOCK_OUT.clear();
        BLOCK_IN.clear();
        listening = false;
        EVENTS.clear();
        QUEUED.set(0);
    }
}
