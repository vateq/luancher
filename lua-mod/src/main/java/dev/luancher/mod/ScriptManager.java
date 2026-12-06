package dev.luancher.mod;

import com.google.gson.JsonArray;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Lists the .lua files in the instance's scripts folder and drives every execution.
 * Scripts are executed (like an executor): each Execute makes a new execution that ends by itself when it has
 * nothing left to do. Clear wipes every running execution. There is no autostart and no per-script stop.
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

    static boolean isSystemFolder(String rel) { return SYSTEM_FOLDERS.contains(rel.replace('\\', '/')); }

    static Path workspaceDir() { return scriptsDir().resolve("workspace"); }

    static void init() {
        try {
            Files.createDirectories(scriptsDir());
            for (String f : SYSTEM_FOLDERS) Files.createDirectories(scriptsDir().resolve(f));
        } catch (IOException e) {
            LuaLog.warn("Luancher", "Could not create the scripts folder: " + e.getMessage());
        }
        refresh();
        LuaLog.info("Luancher", "Lua 5.1.5 ready. Scripts: " + scriptsDir());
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
        if (!Files.exists(resolveSafe(rel))) return rel;
        int slash = rel.lastIndexOf('/');
        String dir = rel.substring(0, slash + 1), name = rel.substring(slash + 1);
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        int dot = !ScriptKinds.extension(name).isEmpty() ? name.length() - ScriptKinds.extension(name).length() : name.lastIndexOf('.');
        if (dot <= 0) dot = name.length();
        String base = name.substring(0, dot), ext = name.substring(dot);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*) \\((\\d+)\\)$").matcher(base);
        int n = 1;
        if (m.matches()) { base = m.group(1); n = Integer.parseInt(m.group(2)) + 1; }
        while (true) {
            String cand = dir + base + " (" + n + ")" + ext;
            if (!Files.exists(resolveSafe(cand))) return cand;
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
        Path src = resolveSafe(rel);
        String to = uniqueName(rel);
        Path dst = resolveSafe(to);
        if (Files.isDirectory(src)) {
            try (Stream<Path> all = Files.walk(src)) {
                for (Path p : (Iterable<Path>) all::iterator) {
                    Path t = dst.resolve(src.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(t); else Files.copy(p, t);
                }
            }
        } else {
            Files.copy(src, dst);
        }
        refresh();
        return to;
    }

    /** Script name = path relative to the scripts folder with "/" separators, e.g. "pvp/aura.lua". */
    static String relName(Path p) {
        return scriptsDir().relativize(p).toString().replace(java.io.File.separatorChar, '/');
    }

    /** Re-scans the folder (including subfolders). */
    public static void refresh() {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(scriptsDir(), 8)) {
            files.filter(p -> Addons.runnable(p.getFileName().toString()) && Files.isRegularFile(p))
                .map(ScriptManager::relName)
                .filter(r -> !r.startsWith(".") && !r.contains("/."))
                .sorted(Comparator.comparing(String::toLowerCase))
                .forEach(found::add);
        } catch (IOException e) {
            LuaLog.error("Luancher", "Could not read the scripts folder: " + e.getMessage());
        }
        FILES.clear();
        FILES.addAll(found);
    }

    public static List<String> files() { return new ArrayList<>(FILES); }

    /** Resolves a relative path inside the scripts folder; refuses anything that escapes it. */
    static Path resolveSafe(String rel) {
        Path root = scriptsDir().toAbsolutePath().normalize();
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Path outside the scripts folder: " + rel);
        return p;
    }

    static void createFolder(String rel) throws IOException {
        Files.createDirectories(resolveSafe(rel));
    }

    /** Moves or renames a file or folder (both relative). Running executions keep running. */
    static void move(String from, String to) throws IOException {
        if (isSystemFolder(from)) throw new IOException(from + " is a system folder: it cannot be renamed or moved");
        Path src = resolveSafe(from), dst = resolveSafe(to);
        if (src.equals(dst)) return;
        if (Files.exists(dst)) throw new IOException("Already exists: " + to);
        if (Files.isDirectory(src) && dst.startsWith(src)) throw new IOException("Cannot move a folder into itself");
        Files.createDirectories(dst.getParent());
        Files.move(src, dst);
        refresh();
    }

    /** Deletes a file or an empty folder. */
    static void delete(String rel) throws IOException {
        if (isSystemFolder(rel)) throw new IOException(rel + " is a system folder: it cannot be deleted");
        Files.delete(resolveSafe(rel));
        refresh();
    }

    /** Executes a script file: a new execution every time. Returns it (it may already have finished or failed). */
    public static LuaScript execute(String name) {
        Path file = resolveSafe(name);
        if (!Files.isRegularFile(file)) throw new IllegalArgumentException("No such script: " + name);
        LuaScript s = new LuaScript(name, file, false);
        LuaLog.info(name, "Executed (#" + s.execution + ")");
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

    public static long runningCount() { return executions().size(); }

    public static long runningCount(String name) {
        long n = 0;
        for (LuaScript s : executions()) if (s.name.equals(name)) n++;
        return n;
    }

    /** Clear: stops every running execution and removes what it created. Game changes stay (see resetGame). */
    public static void clear() {
        int n = 0;
        for (LuaScript s : executions()) { s.kill(null); n++; }
        EXECUTIONS.clear();
        if (console != null && console.isRunning()) console.kill(null);
        Controls.releaseAll();
        LuaLog.warn("Luancher", n == 0 ? "Cleared (nothing was running)" : "Cleared " + n + (n == 1 ? " execution" : " executions"));
    }

    /** Undoes every change scripts made to the game. */
    public static void resetGame() { ServicesApi.resetGame(); }

    /** The Reset button: ends all running code, then undoes what code changed in the game. */
    public static void reset() { clear(); resetGame(); }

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
        for (LuaScript s : EXECUTIONS) s.queue(event, args);
        if (console != null) console.queue(event, args);
    }

    static void tick(Minecraft mc) {
        autorun();
        GameState.tick(mc);
        DialogsApi.tick();
        boolean inGame = mc.player != null && (mc.gui.screen() == null || (mc.gui.screen() instanceof LuaUiScreen && !UiApi.hasFocusedTextBox()));
        String target = mc.player == null ? "" : EntityData.targetKey();
        if (!target.equals(lastTarget)) {
            lastTarget = target;
            broadcast("target", EntityData.targetId());
        }
        String block = mc.player == null ? "" : LuaApi.blockTargetKey();
        if (!block.equals(lastBlock)) {
            lastBlock = block;
            broadcast("blocktarget");
        }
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
