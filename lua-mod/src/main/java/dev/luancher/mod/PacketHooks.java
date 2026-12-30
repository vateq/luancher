package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;

/** Packet observation and blocking for PacketService. Incoming packets arrive on the network thread. */
public final class PacketHooks {
    private PacketHooks() {}

    static final Set<String> BLOCK_OUT = ConcurrentHashMap.newKeySet();
    static final Set<String> BLOCK_IN = ConcurrentHashMap.newKeySet();
    static volatile boolean listening;
    static final Set<LuaScript> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Map<String, Set<LuaScript>> RULES = new HashMap<>();
    private record Notice(String dir, String name, boolean blocked, int flags, long id, long parent, int index,
                          String reason, String script, int hook) {}

    // Only the game thread mutates subscriptions and accounts for delivery. Producers see an immutable
    // snapshot and share one small notice, never a Packet or a Lua reference in a queue.
    private static final class Delivery {
        final AtomicLong overflow = new AtomicLong();
        long scriptDropped, delivered, busy;
        final java.util.ArrayDeque<Notice> pending = new java.util.ArrayDeque<>();
        boolean warned;
        Feed feed;
        ArrayBlockingQueue<Transition> transitions;
    }

    private record Feed(String filter, Boolean out, Delivery delivery, ArrayBlockingQueue<Notice> queue) {
        boolean matches(String name, boolean outgoing) {
            return (out == null || out == outgoing) && name.contains(filter);
        }
    }

    private static final Map<LuaScript, Delivery> DELIVERY = new HashMap<>();
    private static volatile Feed[] feeds = new Feed[0];
    private record Monitor(ArrayBlockingQueue<Transition> queue) {}
    private static volatile Monitor[] monitors = new Monitor[0];
    private record Transition(long connection, String kind, ConnectionProtocol phase, String host, int port, Component reason) {}

    static void watchConnections(LuaScript owner, boolean enabled) {
        Delivery d = delivery(owner);
        if ((d.transitions != null) == enabled) return;
        d.transitions = enabled ? new ArrayBlockingQueue<>(64) : null;
        publishFeeds();
    }

    /** Called only for a protocol change, accepted transfer or actual disconnection. Never run Lua on Netty. */
    public static void connectionEvent(Object connection, String kind, ConnectionProtocol phase, String host, int port, Component reason) {
        Monitor[] targets = monitors;
        if (targets.length == 0) return;
        var event = new Transition(Integer.toUnsignedLong(System.identityHashCode(connection)), kind, phase, host, port, reason);
        for (Monitor target : targets) {
            if (!target.queue.offer(event)) {
                target.queue.poll();
                target.queue.offer(event);
            }
        }
    }

    private static void transitions(LuaScript owner, Delivery d) {
        for (int i = d.transitions.size(); i > 0; i--) {
            Transition e = d.transitions.poll();
            if (e == null) break;
            String reason = null;
            if (e.reason != null) {
                try { reason = e.reason.getString(1024); }
                catch (RuntimeException ex) { LOG.warn("Cannot read disconnection reason", ex); }
            }
            owner.queue("serverconnection", Events.data("ConnectionId", e.connection, "Kind", e.kind,
                "Phase", e.phase.id(), "Host", e.host, "Port", e.host == null ? null : e.port, "Reason", reason));
        }
    }

    private static Delivery delivery(LuaScript s) {
        return DELIVERY.computeIfAbsent(s, k -> new Delivery());
    }

    private static void publishFeeds() {
        monitors = DELIVERY.values().stream().filter(d -> d.transitions != null)
            .map(d -> new Monitor(d.transitions)).toArray(Monitor[]::new);
        feeds = DELIVERY.values().stream().map(d -> d.feed).filter(java.util.Objects::nonNull).toArray(Feed[]::new);
    }

    static void subscribe(LuaScript s, boolean on, String filter, Boolean out) {
        Delivery d = delivery(s);
        if (on) {
            // Changing the filter affects future notices only. StopListening discards the private backlog.
            if (d.feed != null && d.feed.filter.equals(filter) && java.util.Objects.equals(d.feed.out, out)) return;
            d.feed = new Feed(filter, out, d, d.feed == null ? new ArrayBlockingQueue<>(2000) : d.feed.queue);
            LISTENERS.add(s);
        } else {
            d.feed = null;
            LISTENERS.remove(s);
        }
        publishFeeds();
        listening = !LISTENERS.isEmpty();
    }

    static void hookBusy(LuaScript s) { delivery(s).busy++; }

    // Keep the four existing arguments of on("packet", ...) intact. The internal signal adapter
    // consumes the matching metadata from the same FIFO and acknowledges this delivery.
    static Object[] nextNotice(LuaScript s) {
        Delivery d = DELIVERY.get(s);
        Notice n = d == null ? null : d.pending.poll();
        if (n == null) return LuaApi.NONE;
        d.delivered++;
        return LuaApi.of(n.id == 0 ? null : n.id, n.parent == 0 ? null : n.parent,
            n.index == 0 ? null : n.index, n.reason, n.script, n.hook == 0 ? null : n.hook);
    }

    static Map<String, Object> eventStats(LuaScript s) {
        Delivery d = delivery(s);
        long overflow = d.overflow.get();
        return Map.of("Listening", d.feed != null, "Delivered", d.delivered, "QueueDropped", overflow,
            "ScriptDropped", d.scriptDropped, "Dropped", overflow + d.scriptDropped, "Busy", d.busy,
            "Queued", d.feed == null ? 0 : d.feed.queue.size(), "Pending", d.pending.size());
    }

    static void rule(LuaScript owner, boolean out, String name, boolean add) {
        String key = (out ? "out:" : "in:") + name;
        var blocks = out ? BLOCK_OUT : BLOCK_IN;
        if (add) {
            RULES.computeIfAbsent(key, k -> new java.util.HashSet<>()).add(owner);
            blocks.add(name);
        } else {
            // Leave other owners' blocks in place when a spy closes. A separate console
            // execution can still explicitly unblock a rule it did not create.
            var owners = RULES.get(key);
            if (owners != null && owners.remove(owner) && !owners.isEmpty()) return;
            RULES.remove(key);
            blocks.remove(name);
        }
    }

    static List<Map<String, Object>> rules(LuaScript s) {
        var result = new ArrayList<Map<String, Object>>();
        for (String dir : List.of("in", "out")) {
            for (String name : new TreeSet<>(dir.equals("in") ? BLOCK_IN : BLOCK_OUT)) {
                var owners = RULES.getOrDefault(dir + ":" + name, Set.of());
                result.add(Map.of("Direction", dir, "Name", name, "Mine", owners.contains(s), "Owners", owners.size()));
            }
        }
        return result;
    }

    static boolean owns(LuaScript s) {
        for (Move move : MOVES) if (move.owner == s) return true;
        for (var owners : RULES.values()) if (owners.contains(s)) return true;
        return false;
    }

    public static String name(Packet<?> p) {
        try { return p.type().id().getPath(); } catch (Throwable t) { return p.getClass().getSimpleName(); }
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("Luancher/PacketService");

    static void failed(Packet<?> packet, Throwable e) {
        // This path can run on Netty. LuaLog broadcasts to non-thread-safe script queues.
        LOG.error("PacketService failed for {}, forwarding the original packet", name(packet), e);
    }

    static void stale(Packet<?> packet) {
        LOG.warn("Skipped {} because its play listener is no longer active", name(packet));
    }

    public static Packet<?> onOutgoing(Packet<?> packet) {
        try { return outgoing(packet); }
        catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            failed(packet, e);
            return packet;
        }
    }

    private static Packet<?> outgoing(Packet<?> packet) {
        if (!(packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundAttackPacket
                || packet instanceof ServerboundAcceptTeleportationPacket || packet instanceof ServerboundClientTickEndPacket
                || packet instanceof ServerboundConfigurationAcknowledgedPacket)
                && !listening && !PacketSpy.capturing() && BLOCK_OUT.isEmpty()) {
            String id = name(packet);
            if (!PacketHookApi.interested(packet, id, true)) {
                PacketSpy.remember(packet, id, true);
                if (packet instanceof ServerboundResourcePackPacket && Minecraft.getInstance() != null) ChatMessages.onOutgoing(packet);
                return packet;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        boolean main = mc != null && mc.isSameThread();
        // The game sends this after switching its inbound listener to configuration.
        if (main && packet instanceof ServerboundConfigurationAcknowledgedPacket)
            worldChanged();
        if (main && packet instanceof ServerboundAcceptTeleportationPacket) invalidateMoves();
        boolean raw = PacketSpy.RAW.get();
        Packet<?> p = packet;
        boolean catchUp = false;
        if (main && !raw && packet instanceof ServerboundMovePlayerPacket mp && mc.player != null) {
            drainMove(mc.player);
            if (!posThisTick) {
                var prepared = noFall(mp, mc.player);
                catchUp = prepared != mp && prepared.getY(0) != mp.getY(0);
                p = prepared;
            }
        }
        String n = name(p);
        Packet<?> q = p;
        PacketSpy.Trace trace = PacketSpy.capturing() || listening ? new PacketSpy.Trace() : null;
        if (!raw) {
            if (BLOCK_OUT.contains(n)) q = null;
            else if (main) {
                // Hooks decide first. A held-back critical hit is sent raw later, where no hook could cancel it.
                q = PacketHookApi.outgoing(p, trace);
                if (q instanceof ServerboundAttackPacket attack && deferAttack(mc, attack)) {
                    if (trace != null) trace.cancel("Deferred", null, 0);
                    q = null;
                }
            }
        }
        if (main) {
            if (q != packet && !raw) PacketPredictions.dropped(packet, q);
            // Callbacks can send packets themselves. Commit only the final decision, in wire order.
            if (q instanceof ServerboundMovePlayerPacket move) {
                q = acceptMove(mc.player, move, raw, catchUp);
            } else if (q == null && isPositionPacket(packet)) {
                syncPosition = false;
                sendPendingHit();
            } else if (q instanceof ServerboundClientTickEndPacket) {
                try { finishFrame(mc.player); }
                finally { posThisTick = false; }
            }
        }
        if (q != null && mc != null) ChatMessages.onOutgoing(q);
        if (q == null && (p.isTerminal() || p instanceof ServerboundConfigurationAcknowledgedPacket))
            LOG.warn("A packet rule or hook cancelled protocol transition {}", n);
        observe(p, q, n, true, 0, 0, trace);
        return q;
    }

    /** Netty: never read the player or call Lua here. The actual listener identifies the protocol phase. */
    public static Packet<?> onIncoming(Packet<?> p, PacketListener listener) {
        try {
            String n = name(p);
            if (listener instanceof net.minecraft.client.multiplayer.ClientPacketListener && needsGameThread(p, n)
                    && PacketHookApi.canHook(p, n)) return new PacketHookApi.Incoming(p, 0, 0);
            boolean blocked = !BLOCK_IN.isEmpty() && BLOCK_IN.contains(n);
            if (!blocked) {
                if (p instanceof ClientboundResourcePackPushPacket && Minecraft.getInstance() != null) ChatMessages.onIncoming(p);
            } else if (!PacketHookApi.canHook(p, n)) LOG.warn("A packet rule blocked control packet {}", n);
            observe(p, blocked ? null : p, n, false, 0, 0, null);
            return blocked ? null : p;
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            failed(p, e);
            return p;
        }
    }

    static boolean needsGameThread(Packet<?> p, String name) {
        if (p instanceof ClientboundSetHealthPacket || p instanceof ClientboundRespawnPacket
                || PacketSpy.capturing() || !BLOCK_IN.isEmpty() && BLOCK_IN.contains(name)) return true;
        if (listening) for (Feed feed : feeds) if (feed.matches(name, false)) return true;
        if (!(p instanceof ClientboundBundlePacket bundle)) return PacketHookApi.interested(p, name, false);
        // An Iterable need not be reusable. Inspect a streaming bundle only once, on the game thread.
        if (PacketHookApi.bundleHook() || !(bundle.subPackets() instanceof java.util.Collection<?>)) return true;
        // Keep the entire bundle in vanilla's FIFO if any child needs a decision. For an unrelated
        // bundle, remember the child classes without allocating replacement packets or lists.
        for (var child : bundle.subPackets()) {
            String id = name(child);
            // A bundled resource request also feeds the resource-pack service.
            if (child instanceof ClientboundResourcePackPushPacket || needsGameThread(child, id)) return true;
            PacketSpy.remember(child, id, false);
        }
        return false;
    }

    /** Game thread. Keep vanilla bundle dispatch so each hook runs immediately before its own child. */
    static Packet<?> handleIncoming(Packet<?> p, long parent, int index) {
        String id = name(p);
        PacketSpy.Trace trace = PacketSpy.capturing() || listening ? new PacketSpy.Trace() : null;
        Packet<?> result = null;
        if (!BLOCK_IN.contains(id)) {
            if (p instanceof ClientboundBundlePacket bundle) {
                if (!(bundle.subPackets() instanceof java.util.Collection<?>)) {
                    var snapshot = new ArrayList<Packet<? super ClientGamePacketListener>>();
                    bundle.subPackets().forEach(snapshot::add);
                    p = new ClientboundBundlePacket(snapshot);
                }
                Packet<?> edited = PacketHookApi.bundleHook() ? PacketHookApi.incoming(p, 0, 0, trace) : p;
                long bundleId = observe(p, edited, id, false, parent, index, trace);
                if (edited == null) return null;
                var children = new ArrayList<Packet<? super ClientGamePacketListener>>();
                for (var child : ((ClientboundBundlePacket) edited).subPackets())
                    children.add(new PacketHookApi.Incoming(child, bundleId, children.size() + 1));
                return new ClientboundBundlePacket(children);
            }
            result = PacketHookApi.canHook(p, id) ? PacketHookApi.incoming(p, parent, index, trace) : p;
            if (result instanceof ClientboundSetHealthPacket health && health.getHealth() <= 0) invalidateMoves();
            if (result instanceof ClientboundResourcePackPushPacket && Minecraft.getInstance() != null) ChatMessages.onIncoming(result);
        }
        observe(p, result, id, false, parent, index, trace);
        return result;
    }

    private static long observe(Packet<?> original, Packet<?> result, String name, boolean out,
                                long parent, int index, PacketSpy.Trace trace) {
        boolean blocked = result == null;
        boolean modified = !blocked && result != original;
        Packet<?> actual = blocked ? original : result;
        if (blocked && (PacketSpy.capturing() || listening)) {
            if (trace == null) trace = new PacketSpy.Trace();
            if (trace.reason == null) trace.cancel("Block", null, 0);
        }
        long id = PacketSpy.capture(actual, name, out, blocked, modified, parent, index, trace);
        if (!listening) return id;
        Notice notice = null;
        for (Feed feed : feeds) {
            if (!feed.matches(name, out)) continue;
            if (notice == null) notice = new Notice(out ? "sent" : "received", name, blocked,
                (modified ? 1 : 0) | (index > 0 ? 2 : 0), id, parent, index,
                trace == null ? null : trace.reason, trace == null ? null : trace.script, trace == null ? 0 : trace.hookId);
            if (!feed.queue.offer(notice)) feed.delivery.overflow.incrementAndGet();
        }
        return id;
    }

    // 26.3 resets receivedPositionThisTick only on ClientTickEnd, even for several frames in one batch.
    // Fabric's end-of-tick scripts already run on the next side of that boundary.
    private record Move(Packet<?> packet, LuaScript owner, Vec3 start) {}
    private static final java.util.ArrayDeque<Move> MOVES = new java.util.ArrayDeque<>();
    private static final NoFall FALL = new NoFall();
    static volatile boolean posThisTick;
    private static boolean syncPosition, dead;

    public static void beforeTick() {
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) checkDeath(mc.player);
    }

    private static boolean checkDeath(LocalPlayer pl) {
        boolean now = pl.isDeadOrDying();
        if (now && !dead) invalidateMoves();
        dead = now;
        return now;
    }

    static void sendMove(Packet<?> p, LuaScript owner) {
        var mc = Minecraft.getInstance();
        var pl = mc == null ? null : mc.player;
        if (pl != null && checkDeath(pl)) throw new IllegalStateException("Cannot send a position while dead");
        if (!posThisTick && MOVES.isEmpty()) {
            PacketSpy.sendRaw(p);
        } else {
            if (MOVES.size() >= 40) throw new IllegalStateException("Position queue is full (one position per tick)");
            MOVES.add(new Move(p, owner, pl == null ? null : pl.position()));
        }
    }

    private static void drainMove(LocalPlayer pl) {
        if (posThisTick || MOVES.isEmpty() || checkDeath(pl)) return;
        while (!MOVES.isEmpty()) {
            Move next = MOVES.remove();
            if (!pl.position().equals(next.start)) continue; // the player has already moved on
            PacketSpy.sendRaw(next.packet);
            break;
        }
    }

    static boolean isPositionPacket(Packet<?> p) { return p instanceof ServerboundMovePlayerPacket mp && mp.hasPosition(); }

    // Player.attack samples strength at +0.5 before the local cooldown resets. Do not sample it again
    // while waiting for the second position. The server still decides reach, cooldown and damage.
    private static ServerboundAttackPacket pending;
    private static int steps;
    private static double baseY;

    private static boolean eligible(LocalPlayer pl) {
        return pl.isAlive() && pl.onGround() && !pl.getAbilities().flying && !pl.isFallFlying()
            && !pl.isInWater() && !pl.isInLava() && !pl.onClimbable() && !pl.isPassenger() && !pl.isMobilityRestricted();
    }

    private static boolean deferAttack(Minecraft mc, ServerboundAttackPacket attack) {
        if (pending != null) sendPendingHit();
        var pl = mc.player;
        if (!PlayerMods.criticals() || pl == null || mc.level == null || !MOVES.isEmpty() || !eligible(pl)
                || pl.getAttackStrengthScale(.5f) <= .9f
                || !(mc.level.getEntity(attack.entityId()) instanceof LivingEntity target) || !target.isAlive()) return false;
        pending = attack;
        baseY = pl.getY();
        steps = 0;
        return true;
    }

    private static void sendPendingHit() {
        var hit = pending;
        pending = null;
        if (hit == null) return;
        var pl = Minecraft.getInstance().player;
        if (pl != null && !checkDeath(pl)) PacketSpy.sendRaw(hit);
    }

    private static boolean stillGrounded(LocalPlayer pl) {
        return pl.getY() == baseY && PlayerMods.criticals() && eligible(pl);
    }

    private static void finishFrame(LocalPlayer pl) {
        if (pl == null || (pending == null && !syncPosition && MOVES.isEmpty()) || checkDeath(pl)) return;
        drainMove(pl);
        if (pending != null && !stillGrounded(pl)) sendPendingHit();
        if (!posThisTick && (pending != null || syncPosition) && !pl.isPassenger()) {
            // LocalPlayer updates its last position even if we had to strip it. Use current coordinates,
            // through the normal hooks, when the client has no new move to send.
            pl.connection.send(new ServerboundMovePlayerPacket.Pos(pl.getX(), pl.getY(), pl.getZ(),
                pl.onGround(), pl.horizontalCollision));
        }
        if (pending == null || steps < 2) return;
        // Never leave sprint disabled across frames, cancellation, a teleport or Clear.
        boolean sprint = pl.isSprinting();
        if (sprint) PacketSpy.sendRaw(new ServerboundPlayerCommandPacket(pl, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
        try { sendPendingHit(); }
        finally {
            if (sprint) PacketSpy.sendRaw(new ServerboundPlayerCommandPacket(pl, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
        }
    }

    static void afterTick() {
        PacketPredictions.rollback();
    }

    private static void invalidateMoves() {
        MOVES.clear();
        pending = null;
        syncPosition = false;
        FALL.reset();
        PacketSpy.invalidatePositions();
    }

    static void worldChanged() {
        PacketPredictions.forget();
        PacketSpy.worldChanged();
        ServicesApi.forgetScreens();
        resetMoves();
    }

    // Clear does not itself send a ClientTickEnd, so it must not free a used position slot.
    static void resetMoves() {
        Events.resetState();
        dead = false;
        invalidateMoves();
    }

    private static ServerboundMovePlayerPacket position(ServerboundMovePlayerPacket mp,
            double x, double y, double z, boolean ground) {
        return mp.hasRotation()
            ? new ServerboundMovePlayerPacket.PosRot(x, y, z, mp.getYRot(0), mp.getXRot(0), ground, mp.horizontalCollision())
            : new ServerboundMovePlayerPacket.Pos(x, y, z, ground, mp.horizontalCollision());
    }

    private static ServerboundMovePlayerPacket withoutPosition(ServerboundMovePlayerPacket mp, boolean ground) {
        return mp.hasRotation() ? new ServerboundMovePlayerPacket.Rot(mp.getYRot(0), mp.getXRot(0), ground, mp.horizontalCollision())
            : new ServerboundMovePlayerPacket.StatusOnly(ground, mp.horizontalCollision());
    }

    private static ServerboundMovePlayerPacket noFall(ServerboundMovePlayerPacket mp, LocalPlayer pl) {
        if (!mp.hasPosition() || !PlayerMods.noFall() || pl.isFallFlying()) return mp;
        double y = mp.getY(0);
        // Late activation: the upward step takes the entire slot. The next frame will use the latest position.
        if (FALL.needsStepUp(y)) return position(mp, FALL.x(), FALL.y() + 1e-6, FALL.z(), false);
        // A step-up consumed a frame. Catch up without combining two fast downward steps into
        // a single damaging landing. Vanilla terminal speed is below this distance.
        if (syncPosition && FALL.limitDrop(y) != y)
            return position(mp, mp.getX(0), FALL.limitDrop(y), mp.getZ(0), true);
        if (!mp.isOnGround() && FALL.shouldLand(y)) return position(mp, mp.getX(0), y, mp.getZ(0), true);
        return mp;
    }

    private static void track(ServerboundMovePlayerPacket mp) {
        FALL.sent(mp.getX(FALL.x()), mp.getY(FALL.y()), mp.getZ(FALL.z()), mp.isOnGround(), false);
    }

    private static ServerboundMovePlayerPacket acceptMove(LocalPlayer pl, ServerboundMovePlayerPacket mp,
                                                          boolean raw, boolean catchUp) {
        if (mp.hasPosition()) {
            if (posThisTick) {
                syncPosition = true;
                boolean landing = mp.isOnGround() && !(PlayerMods.noFall() && FALL.needsStepUp(FALL.y()));
                mp = withoutPosition(mp, landing);
            } else {
                if (pending != null && (raw || pl == null || !stillGrounded(pl) || mp.getY(0) != baseY)) sendPendingHit();
                syncPosition = catchUp;
                if (pending != null) {
                    double y = baseY + (steps++ == 0 ? .0625 : .01);
                    mp = position(mp, mp.getX(0), y, mp.getZ(0), false);
                    syncPosition = true;
                }
                posThisTick = true;
                if (!raw) PacketSpy.positionSent();
            }
        }
        // A rotation between the descent and the marker must not report a landing before the hit.
        if (!raw && pending != null && steps == 2 && !mp.hasPosition() && mp.isOnGround())
            mp = withoutPosition(mp, false);
        track(mp);
        return mp;
    }

    /** Standalone movement transform used by callers outside the connection wrapper. */
    public static Packet<?> modifyOutgoing(Packet<?> p) {
        if (p instanceof ServerboundAcceptTeleportationPacket) invalidateMoves();
        if (!(p instanceof ServerboundMovePlayerPacket mp) || PacketSpy.RAW.get()) return p;
        var pl = Minecraft.getInstance().player;
        if (pl == null) return p;
        mp = posThisTick && mp.hasPosition() ? withoutPosition(mp, mp.isOnGround()) : noFall(mp, pl);
        track(mp);
        return mp;
    }

    static void drain() {
        // ScriptManager.tick drains every script (including the console) immediately before this call.
        // LuaScript.queue has no return value. Unconsumed metadata counts events rejected by that queue.
        if (DELIVERY.isEmpty()) { PacketSpy.prune(); return; }
        if (DELIVERY.keySet().removeIf(s -> !s.isRunning() && !LISTENERS.contains(s))) publishFeeds();
        for (var entry : DELIVERY.entrySet()) {
            LuaScript s = entry.getKey();
            Delivery d = entry.getValue();
            if (d.transitions != null) transitions(s, d);
            d.scriptDropped += d.pending.size();
            d.pending.clear();
            var queue = d.feed == null ? null : d.feed.queue;
            for (int i = queue == null ? 0 : queue.size(); i > 0; i--) {
                Notice e = queue.poll();
                if (e == null) break;
                // The script queue holds at most 512 events across all services.
                if (d.pending.size() >= 512) { d.scriptDropped++; continue; }
                s.queue("packet", e.dir, e.name, e.blocked, e.flags);
                d.pending.add(e);
            }
            long dropped = d.overflow.get() + d.scriptDropped;
            if (dropped > 0 && !d.warned) {
                d.warned = true;
                LuaLog.warn(s.name, "PacketService dropped " + dropped + " event(s). Use SetEventFilter or GetPackets. "
                    + "GetEventStats reports further losses.");
            }
        }
        PacketSpy.prune();
    }

    static void releaseListeners(LuaScript s) {
        LISTENERS.remove(s);
        listening = !LISTENERS.isEmpty();
        Delivery old = DELIVERY.remove(s);
        if (old != null && (old.feed != null || old.transitions != null)) publishFeeds();
        RULES.entrySet().removeIf(e -> {
            if (!e.getValue().remove(s) || !e.getValue().isEmpty()) return false;
            String k = e.getKey();
            (k.startsWith("out:") ? BLOCK_OUT : BLOCK_IN).remove(k.substring(k.indexOf(':') + 1));
            return true;
        });
        MOVES.removeIf(m -> m.owner == s);
        VersionSpoof.release(s);
    }

    static void clearBlocks() {
        RULES.clear();
        BLOCK_OUT.clear();
        BLOCK_IN.clear();
    }

    /** A world change invalidates packets and replay actions, but live scripts can keep observing new traffic. */
    static void reset() {
        clearBlocks();
        worldChanged();
        posThisTick = false;
        // Producers still holding an old snapshot cannot enqueue into the new session.
        for (Feed f : feeds) f.delivery.feed = new Feed(f.filter, f.out, f.delivery, new ArrayBlockingQueue<>(2000));
        publishFeeds();
        PacketSpy.disconnected();
    }
}
