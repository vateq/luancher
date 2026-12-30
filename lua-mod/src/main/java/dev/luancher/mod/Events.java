package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * EventService: the game's actions (attack, break, click, open a menu, chat...) as events that scripts see before they
 * happen and can cancel. A cancelled event is kept, so EventService.UnCancelEvent(event) can let it happen later
 * (the action runs then). Events run on the game thread, synchronously: every script with a listener answers
 * before the game goes on.
 */
public final class Events {
    private Events() {}

    private record Listener(LuaScript owner, String kind) {}
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    /** Cancelled events that can still be replayed: id -> action. The newest 256 are kept. */
    private record Replay(Runnable action, Set<Integer> recipients) {}
    private static final Map<Long, Replay> REPLAY = new LinkedHashMap<>(64, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Replay> e) { return size() > 256; }
    };
    private static long nextId;
    /** > 0 while a replayed action runs: it is not an event again. */
    private static int bypass;

    static boolean owns(LuaScript s) { for (Listener l : LISTENERS) if (l.owner == s) return true; return false; }

    // Netty can inspect immutable type information, but never the player or the Lua state.
    static boolean interested(Packet<?> p) {
        if (LISTENERS.isEmpty()) return false;
        if (p instanceof ServerboundPlayerActionPacket action)
            return action.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND && wants("swap_hands");
        if (p instanceof ClientboundSetEntityMotionPacket) return wants("velocity");
        if (p instanceof ClientboundExplodePacket) return wants("explosion");
        if (p instanceof ClientboundPlayerPositionPacket) return wants("teleport");
        if (p instanceof ClientboundPlayerCombatKillPacket) return wants("death");
        if (p instanceof ClientboundPlayerChatPacket || p instanceof ClientboundSystemChatPacket s && !s.overlay())
            return wants("chat_message");
        return false;
    }

    static void releaseOwnedBy(LuaScript s) {
        LISTENERS.removeIf(l -> s == null || l.owner == s);
        // A handler can disconnect and still have a live coroutine holding the event.
        if (s == null) resetState();
        else REPLAY.values().removeIf(r -> r.recipients.remove(s.execution) && r.recipients.isEmpty());
    }

    static void resetState() {
        REPLAY.clear();
        lastHealth = -1;
        breakPos = null;
        leftHeldCancelled = breakCancelled = closeCancelled = closeHandled = inClose = false;
        wasSneaking = wasSprinting = false;
    }

    static void register(Map<String, LuaApi.Native> n) {
        // eventListen(kind, enabled?): the script's EventService gets this kind of event ("*" = every kind).
        n.put("eventListen", (sc, l) -> {
            String kind = str(l, 1);
            if (!l.isNoneOrNil(2) && !l.toBoolean(2)) {
                LISTENERS.removeIf(x -> x.owner == sc && x.kind.equals(kind));
                return NONE;
            }
            for (Listener x : LISTENERS) if (x.owner == sc && x.kind.equals(kind)) return NONE;
            LISTENERS.add(new Listener(sc, kind));
            return NONE;
        });
        // eventReplay(id): runs the action of a cancelled event now. True when it was still kept.
        n.put("eventReplay", (sc, l) -> {
            Replay r = REPLAY.remove((long) l.toNumber(1));
            if (r == null) return of(false);
            replay(r.action);
            return of(true);
        });
        n.put("eventKept", (sc, l) -> of(REPLAY.containsKey((long) l.toNumber(1))));
    }

    static void replay(Runnable r) {
        bypass++;
        try { r.run(); }
        catch (Throwable t) { LuaLog.error("EventService", "Could not run the event again: " + t); }
        finally { bypass--; }
    }

    private static boolean wants(String kind) {
        for (Listener l : LISTENERS) if (l.kind.equals(kind) || l.kind.equals("*")) return true;
        return false;
    }

    /** Anything that could fire now (cheap check for the hot paths). */
    public static boolean active() { return !LISTENERS.isEmpty() && bypass == 0; }

    /**
     * Fires an event. Returns true when a script cancelled it; then replay (if any) is kept for UnCancelEvent.
     * data: values for Lua (entity = entity id, x/y/z = block, other keys as they are).
     */
    public static boolean fire(String kind, boolean cancelable, Runnable replay, Map<String, Object> data) {
        if (!active() || !wants(kind)) return false;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) return false;
        long id = ++nextId;
        boolean cancelled = false;
        Set<LuaScript> asked = new HashSet<>();
        for (Listener l : LISTENERS) {
            if (!(l.kind.equals(kind) || l.kind.equals("*")) || !asked.add(l.owner)) continue;
            if (!l.owner.isRunning()) { LISTENERS.remove(l); continue; }
            Object r = l.owner.callSync("event", kind, (double) id, cancelable, cancelled, data);
            if (r instanceof Boolean b && cancelable) cancelled = b;
        }
        if (cancelled && replay != null) {
            Set<Integer> recipients = new HashSet<>();
            for (LuaScript script : asked) if (script.isRunning()) recipients.add(script.execution);
            if (!recipients.isEmpty()) REPLAY.put(id, new Replay(replay, recipients));
        }
        return cancelled;
    }

    public static Map<String, Object> data(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) if (kv[i + 1] != null) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    public static Map<String, Object> block(BlockPos p, Object... more) {
        Map<String, Object> m = data(more);
        m.put("x", (double) p.getX()); m.put("y", (double) p.getY()); m.put("z", (double) p.getZ());
        return m;
    }

    /** What the crosshair is on: entity, block or nothing. */
    public static Map<String, Object> target(HitResult hit, Object... more) {
        if (hit instanceof EntityHitResult eh) { Map<String, Object> m = data(more); m.put("entity", (double) eh.getEntity().getId()); return m; }
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) return block(bh.getBlockPos(), more);
        return data(more);
    }

    // ------------------------------------------------------------------ breaking: one event per block you start on
    private static BlockPos breakPos;
    private static long breakTick = -10;
    private static boolean breakCancelled;

    /** True = do not break. Holding the button on the same block gives one event, not one per tick. */
    public static boolean onBreak(BlockPos pos, net.minecraft.core.Direction face) {
        if (!active() || !wants("break")) { breakPos = null; return false; }
        Minecraft mc = Minecraft.getInstance();
        long now = mc.level == null ? 0 : mc.level.getGameTime();
        if (pos.equals(breakPos) && now - breakTick <= 2) { breakTick = now; return breakCancelled; }
        BlockPos p = pos.immutable();
        breakPos = p;
        breakTick = now;
        breakCancelled = fire("break", true, () -> {
            Minecraft m = Minecraft.getInstance();
            if (m.gameMode != null) m.gameMode.startDestroyBlock(p, face);
        }, block(p, "face", face.getName()));
        return breakCancelled;
    }

    // ------------------------------------------------------------------ inventory close (ESC / E, or the server)
    static boolean closeCancelled;
    /** A close event already ran for the menu that is going away (closeContainer, then setScreen(null)). */
    static boolean closeHandled;
    public static boolean inClose;
    /** A left click was cancelled and the button is still held. */
    public static boolean leftHeldCancelled;

    static Map<String, Object> inventory(net.minecraft.world.inventory.AbstractContainerMenu menu, net.minecraft.network.chat.Component title) {
        String type = "inventory";
        if (menu != null && !(menu instanceof net.minecraft.world.inventory.InventoryMenu)) {
            try {
                var key = net.minecraft.core.registries.BuiltInRegistries.MENU.getKey(menu.getType());
                type = key == null ? "container" : key.getPath();
            } catch (Throwable t) { type = "container"; }
        }
        if (Minecraft.getInstance().gui.screen() instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) type = "creative";
        return data("title", title == null ? "" : title.getString(), "type", type,
            "size", menu == null ? 0.0 : (double) menu.slots.size(), "containerId", menu == null ? 0.0 : (double) menu.containerId);
    }

    /** Gui.setScreen: true = do not change the screen. */
    public static boolean onSetScreen(net.minecraft.client.gui.screens.Screen next) {
        Minecraft mc = Minecraft.getInstance();
        var old = mc.gui.screen();
        if (next != null && next != old) {
            boolean console = next instanceof ConsoleScreen, panel = next instanceof ScriptsScreen;
            boolean scriptUi = next instanceof LuaUiScreen || next instanceof GhostInventoryScreen;
            // Services.Luancher.DisableMenuOpening: keys and buttons open no menus (script code still can)
            if (!scriptUi && LuaScript.running == 0 && mc.player != null && LuancherApi.menusBlocked()) return true;
            if (console) ScriptManager.broadcast("luancheropen", "console");
            else if (panel) ScriptManager.broadcast("luancheropen", "menu");
        }
        boolean oldIsMenu = old instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
        if (closeCancelled && next == null && oldIsMenu) return true;
        if (!active() || next == old || mc.player == null) return false;
        Runnable again = () -> Minecraft.getInstance().gui.setScreen(next);
        // a menu goes away without closeContainer (creative inventory, a script, another screen): that is a close too
        if (oldIsMenu && !(next instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) && !closeHandled
                && !(old instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen && next instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen)) {
            var cs = (net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) old;
            Map<String, Object> d = inventory(cs.getMenu(), cs.getTitle());
            if (old instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) d.put("type", "creative");
            if (fire("inventory_close", true, again, d)) return true;
            closeHandled = true;
        }
        if (next == null) return false;
        if (next.getClass().getName().startsWith("dev.luancher.")) return false;   // Luancher's own screens
        // survival InventoryScreen turns into the creative one by itself: one event, not two
        if (old instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen && next instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) return false;
        if (next instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> cs) {
            closeHandled = false;
            Map<String, Object> d = inventory(cs.getMenu(), cs.getTitle());
            if (next instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) d.put("type", "creative");
            return fire("inventory_open", true, again, d);
        }
        String name = next.getClass().getSimpleName().replace("Screen", "");
        return fire("screen_open", true, again, data("screen", name, "title", next.getTitle() == null ? "" : next.getTitle().getString()));
    }

    /** LocalPlayer.closeContainer (ESC / E in a menu): true = keep it open. */
    public static boolean onCloseContainer() {
        Minecraft mc = Minecraft.getInstance();
        if (!active() || mc.player == null) return false;
        var scr = mc.gui.screen();
        Map<String, Object> d = scr instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> cs
            ? inventory(cs.getMenu(), cs.getTitle()) : inventory(mc.player.containerMenu, null);
        boolean c = fire("inventory_close", true, () -> { var m = Minecraft.getInstance(); if (m.player != null) m.player.closeContainer(); }, d);
        if (c) closeCancelled = true; else closeHandled = true;
        return c;
    }

    /** The server closed the menu: true = keep showing it. */
    public static boolean onServerClose() {
        Minecraft mc = Minecraft.getInstance();
        if (inClose || !active() || mc.player == null) return false;
        if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> cs)) return false;
        Map<String, Object> d = inventory(cs.getMenu(), cs.getTitle());
        d.put("server", true);
        boolean c = fire("inventory_close", true, () -> { var m = Minecraft.getInstance(); if (m.player != null) m.player.clientSideCloseContainer(); }, d);
        if (!c) closeHandled = true;
        return c;
    }

    public static double slotOf(net.minecraft.world.InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (hand == net.minecraft.world.InteractionHand.OFF_HAND || mc.player == null) return 41;
        return mc.player.getInventory().getSelectedSlot() + 1;
    }

    // ------------------------------------------------------------------ sneak / sprint (watched every tick, not cancelable)
    private static boolean wasSneaking, wasSprinting;

    static void tick(Minecraft mc) {
        closeCancelled = false;
        if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) closeHandled = false;
        if (mc.player == null) return;
        boolean sneak = mc.player.isShiftKeyDown(), sprint = mc.player.isSprinting();
        if (sneak != wasSneaking) { wasSneaking = sneak; fire("sneak", false, null, data("on", sneak)); }
        if (sprint != wasSprinting) { wasSprinting = sprint; fire("sprint", false, null, data("on", sprint)); }
    }

    // ------------------------------------------------------------------ packets
    /** Outgoing packet: true = drop it. */
    static boolean outgoingPacket(Packet<?> p) {
        if (!active()) return false;
        if (p instanceof ServerboundPlayerActionPacket a && a.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND)
            return fire("swap_hands", true, () -> PacketSpy.sendRaw(p), data());
        return false;
    }

    /** Health from the last set_health packet (entity data can change the player's health before it arrives). */
    private static float lastHealth = -1;

    private static String incomingKind(Packet<?> p) {
        Minecraft mc = Minecraft.getInstance();
        if (p instanceof ClientboundSetHealthPacket) return "damage";
        if (p instanceof ClientboundSetEntityMotionPacket m) return mc.player != null && m.id() == mc.player.getId() ? "velocity" : null;
        if (p instanceof ClientboundExplodePacket) return "explosion";
        if (p instanceof ClientboundPlayerPositionPacket) return "teleport";
        if (p instanceof ClientboundPlayerCombatKillPacket k) return mc.player != null && k.playerId() == mc.player.getId() ? "death" : null;
        if (p instanceof ClientboundSystemChatPacket s) return s.overlay() ? null : "chat_message";
        if (p instanceof ClientboundPlayerChatPacket) return "chat_message";
        return null;
    }

    /** Incoming packet on the game thread, before the game handles it: true = drop it. */
    static boolean incomingPacket(Packet<?> p) {
        float previous = lastHealth;
        if (p instanceof ClientboundSetHealthPacket health) lastHealth = health.getHealth();
        if (!active()) return false;
        String kind = incomingKind(p);
        if (kind == null || !wants(kind)) return false;
        Minecraft mc = Minecraft.getInstance();
        Runnable again = () -> PacketSpy.process(p);
        Map<String, Object> d;
        switch (kind) {
            case "damage" -> {
                ClientboundSetHealthPacket h = (ClientboundSetHealthPacket) p;
                float old = previous >= 0 ? previous : mc.player == null ? h.getHealth() : mc.player.getHealth();
                if (h.getHealth() >= old) return false;        // only when health goes down
                d = data("amount", (double) (old - h.getHealth()), "health", (double) h.getHealth(), "old", (double) old);
            }
            case "velocity" -> {
                var v = ((ClientboundSetEntityMotionPacket) p).movement();
                d = data("vx", v.x, "vy", v.y, "vz", v.z);
            }
            case "explosion" -> {
                ClientboundExplodePacket e = (ClientboundExplodePacket) p;
                Map<String, Object> m = data("px", e.center().x, "py", e.center().y, "pz", e.center().z);
                e.playerKnockback().ifPresent(k -> { m.put("vx", k.x); m.put("vy", k.y); m.put("vz", k.z); });
                d = m;
            }
            case "teleport" -> {
                var c = ((ClientboundPlayerPositionPacket) p).change().position();
                d = data("px", c.x, "py", c.y, "pz", c.z);
            }
            case "death" -> d = data("message", ((ClientboundPlayerCombatKillPacket) p).message().getString());
            default -> {
                String text = "", sender = "";
                if (p instanceof ClientboundSystemChatPacket s) text = s.content().getString();
                else if (p instanceof ClientboundPlayerChatPacket c) {
                    text = c.body().content();
                    var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(c.sender());
                    sender = info == null ? "" : info.getProfile().name();
                }
                d = data("message", text, "sender", sender);
            }
        }
        return fire(kind, true, again, d);
    }
}
