package dev.luancher.mod;

import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/**
 * Failure boundary for code entered by Minecraft, including worker threads.
 * Hot mixins read one volatile flag directly. Do not wrap vanilla continuations in a retry.
 */
public enum ClientFeature {
    THEME, KEYS, SCRIPT_DIRECTORY, BRIDGE, CLEANUP, MENUS, CONSOLE, PANEL, CLEAR, COMMANDS, ACTIONS, CHAT, CONNECTION,
    PACKET_TICK, PACKET_DRAIN, SCRIPT_TICK, SERVICES, SWARM, SELF_TEST,
    SILENT_LOOK, EVENTS, CLICK, BREAK, INTERACT, INVENTORY, CLOSE, SCREEN, RESPAWN, JUMP, SLOT, MOUSE, MENU_KEYS,
    PLAYER, POTIONS, CAMERA, CAMERA_MOVEMENT, CAMERA_PICK, TIMER, SLOWDOWN, FRICTION, COLLISION, VELOCITY,
    LEVEL, WORLD, ENTITIES, CHUNKS, BLOCK_ENTITIES, BLOCK_SYNC, TARGET, ITEMS, PARTICLES, EFFECTS, SOUND_EVENTS, DIALOGS,
    UI, UI_INPUT, TEXT, FONT_DISCOVERY, FRAME, RELOAD, HUD, HUD_FRAMES, LOGO, DEBUG_HUD, GIZMOS, GLOW, HITBOX,
    MODELS, MODEL_LAYER, XRAY, ITEM_PHYSICS, TEXTURES, HIDE, NAME, GAME_MODE, TITLE, BRAND, VERSION, PROTOCOL;

    public static boolean onClientThread() {
        var client = net.minecraft.client.Minecraft.getInstance();
        return client != null && client.isSameThread();
    }

    private volatile boolean disabled;

    public boolean disabled() { return disabled; }

    public void fail(Throwable error) {
        if (error instanceof VirtualMachineError fatal && !(fatal instanceof StackOverflowError)) throw fatal;
        synchronized (this) {
            if (disabled) return;
            disabled = true;
        }
        // Never feed engine failures back to a broken log handler or touch Minecraft from Netty.
        LuaLog.engineFailure(name(), error);
    }

    public void run(Runnable task) {
        if (!disabled) cleanup(task);
    }

    /** Cleanup must still be attempted even if the corresponding feature has stopped. */
    void cleanup(Runnable task) {
        try { task.run(); }
        catch (Throwable failure) { fail(failure); }
    }

    <T> void accept(T value, Consumer<T> task) {
        if (disabled) return;
        try { task.accept(value); }
        catch (Throwable failure) { fail(failure); }
    }

    /** If a UI listener breaks, leave the original event with Minecraft. */
    boolean allow(BooleanSupplier task) { return evaluate(task, true); }

    boolean handled(BooleanSupplier task) { return evaluate(task, false); }

    private boolean evaluate(BooleanSupplier task, boolean fallback) {
        if (disabled) return fallback;
        try { return task.getAsBoolean(); }
        catch (Throwable failure) { fail(failure); return fallback; }
    }

    static void reset() {
        for (ClientFeature f : values()) f.disabled = false;
    }
}
