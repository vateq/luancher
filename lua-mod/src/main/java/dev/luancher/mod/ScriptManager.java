package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Lists the .lua files in the instance's scripts folder and drives every execution.
 * Scripts are executed (like an executor): each Execute makes a new execution that ends by itself when it has
 * nothing left to do. Clear ends the runs of one script, End (clear()) wipes everything. The autorun folder runs once at startup.
 */
public final class ScriptManager {
    private ScriptManager() {}

    private static final List<String> FILES = new ArrayList<>();
    private static final List<LuaScript> EXECUTIONS = new ArrayList<>();
    private static final Map<LuaScript, Long> LAST_CHAT = new java.util.WeakHashMap<>();
    private static LuaScript console;
    private static String lastTarget = "";
    private static String lastBlock = "";

    public static Path scriptsDir() { return FabricLoader.getInstance().getGameDir().resolve("scripts"); }

    /**
     * Folders every instance has, which cannot be renamed, moved or deleted:
     * autorun (runs by itself when Minecraft starts), workspace (files scripts read and write, e.g. configs,
     * through FileService) and libraries (modules for require).
     */
    public static final List<String> SYSTEM_FOLDERS = List.of("autorun", "libraries", "workspace");

    static boolean isSystemFolder(String rel) { return SYSTEM_FOLDERS.stream().anyMatch(rel::equalsIgnoreCase); }

    static ScriptFiles disk() { return new ScriptFiles(scriptsDir()); }

    static Path workspaceDir() { return scriptsDir().resolve("workspace"); }

    static void prepareScripts() {
        var files = disk();
        for (String folder : SYSTEM_FOLDERS) {
            try { files.mkdir(folder); }
            catch (IOException | SecurityException e) {
                LuaLog.local(LuaLog.Level.WARN, "Luancher", "Cannot prepare scripts/" + folder + ": " + e.getMessage());
            }
        }
        refresh();
    }

    static void init() {
        ClientFeature.SCRIPT_DIRECTORY.run(ScriptManager::prepareScripts);
        ClientFeature.MODELS.run(ModelRenderer::init);
        ClientFeature.WORLD.run(WorldEvents::init);
        ClientFeature.FRAME.run(ClientViewApi::init);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            ClientFeature.LEVEL.cleanup(Ghost::forget);
            ClientFeature.MODELS.cleanup(ModelApi::detachAll);
            ClientFeature.LEVEL.cleanup(DrawingTarget::disconnect);
            ClientFeature.LEVEL.cleanup(() -> levelChanged(null));
            ClientFeature.HUD.cleanup(HudApi::resetGame);
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register(
            (mc, level) -> ClientFeature.LEVEL.cleanup(() -> levelChanged(level)));
        LuaLog.info("Luancher", "Lua 5.1.5 ready. Scripts: " + scriptsDir());
    }

    /** A dimension change may replace the client level without a disconnect or a player-less tick. */
    static void levelChanged(net.minecraft.client.multiplayer.ClientLevel level) {
        ClientFeature.SELF_TEST.cleanup(SelfTest::cancel);
        ClientFeature.PARTICLES.cleanup(ParticleEvents::levelChanged);
        ClientFeature.HUD.cleanup(() -> HudApi.levelChanged(level));
        ClientFeature.WORLD.cleanup(() -> WorldEvents.levelChanged(level));
        ClientFeature.EFFECTS.cleanup(() -> LocalEffects.release(null));
        ClientFeature.BLOCK_SYNC.cleanup(WorldEdits::forget);
        ClientFeature.ENTITIES.cleanup(EntityData::forget);
        ClientFeature.HITBOX.cleanup(Hitboxes::resetAll);
        ClientFeature.XRAY.cleanup(() -> XRay.BLOCKS.clear());
        ClientFeature.CAMERA.cleanup(Controls::forgetCamera);
        ClientFeature.CAMERA_MOVEMENT.cleanup(CameraMods::levelChanged);
        ClientFeature.INVENTORY.cleanup(() -> Ghost.checkInventory(Minecraft.getInstance().player));
        ClientFeature.SILENT_LOOK.cleanup(SilentLook::forget);
        ClientFeature.ITEMS.cleanup(Items::forget);
        lastTarget = lastBlock = "";
    }

    private static boolean autorunDone;

    /** Runs every script in scripts/autorun once, when Minecraft has started (the first tick). */
    static void autorun() {
        if (autorunDone) return;
        autorunDone = true;
        List<String> list = new ArrayList<>();
        for (String f : files()) if (f.startsWith("autorun/")) list.add(f);
        if (list.isEmpty()) return;
        LuaLog.info("Luancher", "Autorun: " + String.join(", ", list));
        for (String f : list) {
            try { execute(f); } catch (Exception e) { LuaLog.error(f, "Autorun failed: " + e.getMessage()); }
        }
    }

    /**
     * A free name for a new file or folder: "aura.lua" when it is free, otherwise "aura (1).lua", "aura (2).lua"...
     * Double extensions stay together ("x.blocks.lua" becomes "x (1).blocks.lua").
     */
    static String uniqueName(String rel) {
        if (!Files.exists(resolveSafe(rel), NOFOLLOW_LINKS)) return rel;
        int slash = rel.lastIndexOf('/');
        String dir = rel.substring(0, slash + 1), name = rel.substring(slash + 1);
        int dot = !ScriptKinds.extension(name).isEmpty() ? name.length() - ScriptKinds.extension(name).length() : name.lastIndexOf('.');
        if (dot <= 0) dot = name.length();
        String base = name.substring(0, dot), ext = name.substring(dot);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*) \\((\\d+)\\)$").matcher(base);
        int n = 1;
        if (m.matches()) { base = m.group(1); n = Integer.parseInt(m.group(2)) + 1; }
        while (true) {
            String cand = dir + base + " (" + n + ")" + ext;
            if (!Files.exists(resolveSafe(cand), NOFOLLOW_LINKS)) return cand;
            n++;
        }
    }

    /** Checks a typed path ("pvp/combat/aura.lua"): no empty parts, "..", hidden names or characters Windows refuses. */
    static String cleanPath(String typed) {
        String t = typed.trim().replace('\\', '/');
        while (t.startsWith("/")) t = t.substring(1);
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        if (t.isEmpty()) throw new IllegalArgumentException("Type a name");
        for (String part : t.split("/")) {
            String p = part.trim();
            if (p.isEmpty() || p.equals("..") || p.startsWith(".") || p.matches(".*[:*?\"<>|].*") || p.endsWith("."))
                throw new IllegalArgumentException("Name not allowed: " + part);
        }
        return t;
    }

    /** Copies a file (or a folder with everything in it) to a free name next to it. Returns the new path. */
    static String duplicate(String rel) throws IOException {
        String to = uniqueName(rel);
        disk().copy(rel, to);
        refresh();
        return to;
    }

    /** Re-scan without following links. An inaccessible root must not leave stale autorun entries. */
    public static void refresh() {
        List<String> found = new ArrayList<>();
        try {
            for (var entry : disk().scan("", 8, false))
                if (!entry.directory() && Addons.runnable(entry.name())) found.add(entry.rel());
            found.sort(String.CASE_INSENSITIVE_ORDER);
        } catch (IOException | UncheckedIOException | SecurityException e) {
            LuaLog.error("Luancher", "Could not read the scripts folder: " + e.getMessage());
        }
        LAST.keySet().retainAll(new java.util.HashSet<>(found));
        FILES.clear();
        FILES.addAll(found);
    }

    public static List<String> files() { return new ArrayList<>(FILES); }

    /** Resolves a relative path inside the scripts folder; refuses anything that escapes it. */
    static Path resolveSafe(String rel) {
        try { return disk().child(rel); }
        catch (IOException e) { throw new IllegalArgumentException(e.getMessage(), e); }
    }

    static void createFolder(String rel) throws IOException {
        disk().mkdir(rel);
    }

    /** Moves or renames a file or folder (both relative). Running executions keep running. */
    static void move(String from, String to) throws IOException {
        disk().move(from, to);
        refresh();
    }

    /** Deletes a file or an empty folder. */
    static void delete(String rel) throws IOException {
        disk().delete(rel);
        refresh();
    }

    /** Executes a script file: a new execution every time. Returns it (it may already have finished or failed). */
    public static LuaScript execute(String name) { return execute(name, false); }

    static LuaScript execute(String name, boolean profile) {
        Path file = resolveSafe(name);
        if (!Files.exists(file, NOFOLLOW_LINKS) || Files.isDirectory(file, NOFOLLOW_LINKS))
            throw new IllegalArgumentException("No such script: " + name);
        LuaScript s = new LuaScript(name, file, false);
        LuaLog.info(name, "Executed (#" + s.execution + ")");
        if (profile) s.profile = new ScriptDiagnostics();
        LAST.put(name, s);
        if (s.start()) EXECUTIONS.add(s);
        return s;
    }

    private static final java.util.Map<String, LuaScript> LAST = new java.util.HashMap<>();

    /** The latest execution of a file (running or not), for its status and last error. */
    public static LuaScript last(String name) { return LAST.get(name); }

    /** Running executions, oldest first. */
    public static List<LuaScript> executions() {
        EXECUTIONS.removeIf(s -> !s.isRunning());
        return new ArrayList<>(EXECUTIONS);
    }

    public static long runningCount() {
        long n = 0;
        for (LuaScript s : EXECUTIONS) if (s.isRunning()) n++;
        return n;
    }

    /** Only queried while the console is visible. Includes its own execution, if any. */
    static long droppedEvents() {
        long dropped = console != null && console.isRunning() ? console.eventsDropped() : 0;
        for (LuaScript s : EXECUTIONS) if (s.isRunning()) dropped += s.eventsDropped();
        return dropped;
    }

    public static long runningCount(String name) {
        long n = 0;
        for (LuaScript s : EXECUTIONS) if (s.isRunning() && s.name.equals(name)) n++;
        return n;
    }

    /** Per-file bridge row. The most recent execution may have ended while an older one is still running. */
    static Map<String, Object> scriptStatus(String name) {
        var row = new java.util.LinkedHashMap<String, Object>();
        long count = runningCount(name);
        row.put("name", name);
        row.put("running", count > 0);
        row.put("executions", count);
        LuaScript sc = last(name);
        if (sc != null) {
            row.put("lastExecution", sc.execution);
            row.put("lastStatus", sc.status().name().toLowerCase(java.util.Locale.ROOT));
            if (sc.lastError() != null) {
                row.put("lastError", sc.lastError());
                row.put("errorCount", sc.errorCount());
                row.put("errorKind", sc.errorKind().name().toLowerCase(java.util.Locale.ROOT));
                if (sc.errorLine() >= 0) row.put("errorLine", sc.errorLine() + 1);
            }
        }
        return row;
    }

    /** The Clear button: ends the runs of one file ("console" for F9 and Docs code). Other scripts keep running. */
    public static int clear(String name) {
        int n = 0;
        if (name.equals("console")) {
            if (console != null && console.isRunning()) { console.kill(null); n++; }
        } else {
            for (LuaScript s : executions()) if (s.name.equals(name)) { s.kill(null); n++; }
            EXECUTIONS.removeIf(s -> !s.isRunning());
            LuaScript last = LAST.get(name);
            if (last != null) last.profile = null;
        }
        // A finished run left its changes without an owner. Undo them only when no other code can be using them.
        if (EXECUTIONS.isEmpty() && (console == null || !console.isRunning())) resetGame();
        LuaLog.warn("Luancher", n == 0 ? name + " is not running" : "Cleared " + name + (n == 1 ? "" : " (" + n + " runs)"));
        return n;
    }

    /** The End key: ends all code and undoes changes left behind by executions that finished on their own. */
    public static void clear() {
        ClientFeature.reset();
        ClientFeature.SELF_TEST.cleanup(SelfTest::cancel);
        int n = 0;
        for (LuaScript s : executions()) { ClientFeature.SCRIPT_TICK.cleanup(() -> s.kill(null)); n++; }
        EXECUTIONS.clear();
        for (var script : LAST.values()) script.profile = null;
        if (console != null && console.isRunning()) { ClientFeature.CONSOLE.cleanup(() -> console.kill(null)); n++; }
        LAST_CHAT.clear();
        ClientFeature.ACTIONS.cleanup(() -> ActionApi.cancel(null));
        ClientFeature.SERVICES.cleanup(() -> ModsApi.release(null));
        ClientFeature.MODELS.cleanup(() -> ModelApi.release(null));
        ClientFeature.EFFECTS.cleanup(() -> LocalEffects.release(null));
        ClientFeature.TEXTURES.cleanup(Textures::clearImages);
        ClientFeature.UI.cleanup(Shapes::clearCache);
        LuancherApi.chatLogs = LuancherApi.chatRun = false;
        if (LuancherApi.customTitle != null) {
            LuancherApi.customTitle = null;
            ClientFeature.TITLE.cleanup(() -> Minecraft.getInstance().updateTitle());
        }
        ClientFeature.SILENT_LOOK.cleanup(SilentLook::stop);
        synchronized (ServicesApi.NOTIFICATIONS) { ServicesApi.NOTIFICATIONS.clear(); }
        resetGame();
        LuaLog.warn("Luancher", n == 0 ? "Cleared (nothing was running)" : "Cleared " + n + (n == 1 ? " execution" : " executions"));
    }

    /** Undoes every change scripts made to the game. */
    public static void resetGame() { ServicesApi.resetGame(); }

    /** Ends all running code, then undoes what code changed in the game. */
    public static void reset() { clear(); }

    public static LuaScript console() {
        if (console == null) console = new LuaScript("console", null, true);
        return console;
    }

    static boolean allowChat(LuaScript s) {
        long now = System.nanoTime();
        Long last = LAST_CHAT.get(s);
        if (last != null && now - last < 1_000_000_000L) return false;
        LAST_CHAT.put(s, now);
        return true;
    }

    /** Sends an event to every running execution (and the console). */
    public static void broadcast(String event, Object... args) {
        // Background translators and other workers can log while a tick drains the Lua queues.
        var mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            // Read only the published cutoff here. Iterate the live list on the
            // client thread, without keeping any closed Lua states in the queue.
            long cutoff = LuaScript.latestRun;
            mc.execute(() -> ClientFeature.EVENTS.run(() -> deliver(event, args, cutoff)));
            return;
        }
        deliver(event, args, Long.MAX_VALUE);
    }

    private static void deliver(String event, Object[] args, long cutoff) {
        for (LuaScript s : EXECUTIONS) if (s.runId <= cutoff) s.queue(event, args);
        if (console != null && console.runId <= cutoff) console.queue(event, args);
    }

    static boolean watching(LuaScript.Signal signal) {
        if (console != null && console.listening(signal)) return true;
        for (int i = 0; i < EXECUTIONS.size(); i++) if (EXECUTIONS.get(i).listening(signal)) return true;
        return false;
    }

    static void notifySignal(LuaScript.Signal signal, Object... args) {
        for (var script : EXECUTIONS) if (script.listening(signal)) script.queue(signal.name(), args);
        if (console != null && console.listening(signal)) console.queue(signal.name(), args);
    }

    static void tick(Minecraft mc) {
        autorun();
        ClientFeature.LEVEL.accept(mc, GameState::tick);
        ClientFeature.ITEMS.accept(mc, Items::tick);
        ClientFeature.WORLD.accept(mc.level, WorldEvents::tick);
        ClientFeature.HUD_FRAMES.run(ClientViewApi::tick);
        ClientFeature.EFFECTS.run(LocalEffects::tick);
        ClientFeature.PARTICLES.run(ParticleEvents::tick);
        ClientFeature.MODELS.run(ModelImports::expire);
        ClientFeature.MODELS.run(ModelApi::tick);
        ClientFeature.DIALOGS.run(DialogsApi::tick);
        ClientFeature.TARGET.accept(mc, ScriptManager::targets);
        tickScripts(mc);
    }

    private static void targets(Minecraft mc) {
        if (watching(LuaScript.Signal.target)) {
            String target = mc.player == null ? "" : EntityData.targetKey();
            if (lastTarget != null && !target.equals(lastTarget)) notifySignal(LuaScript.Signal.target, EntityData.targetId());
            lastTarget = target;
        } else lastTarget = null;
        if (watching(LuaScript.Signal.blocktarget)) {
            String block = mc.player == null ? "" : LuaApi.blockTargetKey();
            if (lastBlock != null && !block.equals(lastBlock)) notifySignal(LuaScript.Signal.blocktarget);
            lastBlock = block;
        } else lastBlock = null;
    }

    private static void tickScripts(Minecraft mc) {
        if (EXECUTIONS.isEmpty() && (console == null || !console.isRunning())) {
            Controls.tick();
            return;
        }
        boolean inGame = GameState.inGame() && (mc.gui.screen() == null || (mc.gui.screen() instanceof LuaUiScreen && !UiApi.hasFocusedTextBox()));
        for (LuaScript s : executions()) {
            if (!s.isRunning()) continue;
            if (inGame && (!s.watchedKeys.isEmpty() || s.watchAllKeys)) {
                java.util.Set<Integer> codes = s.watchedKeys;
                if (s.watchAllKeys) { codes = new LinkedHashSet<>(ALL_KEYS); codes.addAll(s.watchedKeys); }
                for (int code : codes) {
                    boolean down = isDown(mc, code);
                    boolean was = s.pressedKeys.contains(code);
                    if (down != was) {
                        if (down) s.pressedKeys.add(code); else s.pressedKeys.remove(code);
                        s.queue("key", keyName(code), down);
                    }
                }
            }
            s.tick();
        }
        EXECUTIONS.removeIf(s -> !s.isRunning());
        if (console != null) console.tick();
        Controls.tick();
    }

    /** Keys reported by UserInputService.InputBegan/InputEnded. Negative codes are mouse buttons. */
    private static final java.util.Set<Integer> ALL_KEYS = new LinkedHashSet<>();
    static {
        String[] names = {"a","b","c","d","e","f","g","h","i","j","k","l","m","n","o","p","q","r","s","t","u","v","w","x","y","z",
            "0","1","2","3","4","5","6","7","8","9","f1","f2","f3","f4","f5","f6","f7","f8","f9","f10","f11","f12",
            "space","enter","tab","backspace","escape","left.shift","right.shift","left.control","right.control","left.alt","right.alt",
            "up","down","left","right","insert","delete","home","end","page.up","page.down","caps.lock",
            "grave.accent","minus","equal","left.bracket","right.bracket","backslash","semicolon","apostrophe","comma","period","slash",
            "keypad.0","keypad.1","keypad.2","keypad.3","keypad.4","keypad.5","keypad.6","keypad.7","keypad.8","keypad.9"};
        for (String n : names) {
            try { ALL_KEYS.add(LuaApi.keyCode(n)); } catch (Exception ignored) { }
        }
        ALL_KEYS.add(-1); ALL_KEYS.add(-2); ALL_KEYS.add(-3); ALL_KEYS.add(-4); ALL_KEYS.add(-5);
    }

    static boolean isDown(Minecraft mc, int code) {
        if (Controls.simulatedDown(code)) return true;
        if (code == -1) return mc.mouseHandler.isLeftPressed();
        if (code == -2) return mc.mouseHandler.isRightPressed();
        if (code == -3) return mc.mouseHandler.isMiddlePressed();
        if (code < -3) return MouseButtons.isDown(-code);
        return InputConstants.isKeyDown(code);
    }

    static String keyName(int code) {
        if (code < 0) return "mouse" + (-code);
        String name = InputConstants.Type.KEYBOARD.getOrCreate(code).getName();
        return name.startsWith("key.keyboard.") ? name.substring("key.keyboard.".length()) : name;
    }
}
