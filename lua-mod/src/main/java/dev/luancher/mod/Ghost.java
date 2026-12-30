package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.UUID;

/** Client-only name, game mode and inventory overrides, ordered by the most recent write. */
public final class Ghost {
    private Ghost() {}

    static volatile String name;
    private static final LinkedHashMap<LuaScript, String> names = new LinkedHashMap<>();
    private static final LinkedHashMap<LuaScript, Mode> modes = new LinkedHashMap<>();
    private static MultiPlayerGameMode session;
    private static Mode original;
    private static boolean writingMode;

    private static WeakReference<LocalPlayer> player = new WeakReference<>(null);
    private static final HashMap<Integer, Slot> slots = new HashMap<>();

    private static final class Slot {
        final ItemStack original;
        final LinkedHashMap<LuaScript, ItemStack> layers = new LinkedHashMap<>();
        ItemStack snapshot;

        Slot(ItemStack original) { this.original = original.copy(); }

        boolean current(ItemStack item) {
            return item == layers.lastEntry().getValue() && ItemStack.matches(item, snapshot);
        }
    }

    static void forgetItems() {
        slots.clear();
        player.clear();
    }

    static void checkInventory(LocalPlayer current) {
        if (!slots.isEmpty() && !player.refersTo(current)) forgetItems();
    }

    static void showItem(LuaScript owner, LocalPlayer target, int index, ItemStack stack) {
        checkInventory(target);
        if (!player.refersTo(target)) player = new WeakReference<>(target);
        var inv = target.getInventory();
        var current = inv.getItem(index);
        Slot slot = slots.get(index);
        if (slot == null || !slot.current(current)) slot = new Slot(current);
        // Never install the shared EMPTY singleton. A server clear of this slot must be distinguishable.
        if (stack == ItemStack.EMPTY) stack = new ItemStack(stack.getItem(), 0);
        inv.setItem(index, stack);
        var displayed = inv.getItem(index);
        slot.layers.putLast(owner, displayed);
        slot.snapshot = displayed.copy();
        slots.put(index, slot);
    }

    static void resetItems(LuaScript owner) {
        if (slots.isEmpty()) return;
        var target = Minecraft.getInstance().player;
        if (target == null || !player.refersTo(target)) { forgetItems(); return; }
        var inv = target.getInventory();
        slots.entrySet().removeIf(entry -> {
            int index = entry.getKey();
            Slot slot = entry.getValue();
            if (!slot.current(inv.getItem(index))) return true;
            if (owner != null) {
                boolean visible = slot.layers.lastEntry().getKey() == owner;
                slot.layers.remove(owner);
                if (!visible) return false;
            }
            if (owner == null || slot.layers.isEmpty()) {
                inv.setItem(index, slot.original);
                return true;
            }
            var restored = slot.layers.lastEntry().getValue();
            inv.setItem(index, restored);
            slot.snapshot = restored.copy();
            return false;
        });
        if (slots.isEmpty()) player.clear();
    }

    private record Mode(GameType current, GameType previous) {
        static Mode read(MultiPlayerGameMode game) {
            return new Mode(game.getPlayerMode(), game.getPreviousPlayerMode());
        }
    }

    static void setName(LuaScript owner, String value) {
        names.putLast(owner, value);
        name = value;
    }

    static void setMode(LuaScript owner, GameType value) {
        var mc = Minecraft.getInstance();
        var game = mc.gameMode;
        if (game == null || mc.player == null) throw new IllegalStateException("Join a world first");
        if (!matches(game)) {
            forgetMode();
            original = Mode.read(game);
            session = game;
        }
        writingMode = true;
        try {
            game.setLocalMode(value);
            modes.putLast(owner, Mode.read(game));
        } finally {
            writingMode = false;
        }
    }

    // Even a server update to the same mode supersedes the local override.
    public static void onModeWrite(MultiPlayerGameMode game) {
        if (!writingMode && session == game) forgetMode();
    }

    private static boolean matches(MultiPlayerGameMode game) {
        return session != null && session == game && !modes.isEmpty()
            && modes.lastEntry().getValue().equals(Mode.read(game));
    }

    private static void forgetMode() {
        session = null;
        original = null;
        modes.clear();
    }

    static void forget() {
        forgetItems();
        forgetMode();
        names.clear();
        name = null;
    }

    static void finish(LuaScript owner) {
        LuaScript.preserve(names, owner);
        LuaScript.preserve(modes, owner);
        for (Slot slot : slots.values()) LuaScript.preserve(slot.layers, owner);
    }

    /** Undo this execution on failure, or all overrides on Clear. Never write into a new session. */
    static void reset(LuaScript owner) {
        resetItems(owner);
        if (owner == null) names.clear();
        else names.remove(owner);
        name = names.isEmpty() ? null : names.lastEntry().getValue();
        if (session == null) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || !matches(mc.gameMode)) {
            forgetMode();
            return;
        }
        if (owner != null && modes.remove(owner) == null) return;
        Mode restore = owner == null || modes.isEmpty() ? original : modes.lastEntry().getValue();
        if (owner == null || modes.isEmpty()) forgetMode();
        if (restore.equals(Mode.read(mc.gameMode))) return;
        writingMode = true;
        try { mc.gameMode.setLocalMode(restore.current, restore.previous); }
        finally { writingMode = false; }
    }

    public static Component nameFor(Player p) {
        String n = name;
        if (n == null) return null;
        Minecraft mc = Minecraft.getInstance();
        return p == mc.player ? Component.literal(n) : null;
    }

    public static Component nameFor(UUID id) {
        String n = name;
        if (n == null || id == null) return null;
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && id.equals(mc.player.getUUID()) ? Component.literal(n) : null;
    }
}
