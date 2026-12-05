package dev.luancher.mod;

import party.iroiro.luajava.Lua;
import party.iroiro.luajava.LuaException;
import party.iroiro.luajava.lua51.Lua51;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One execution of a script file (or the F9 console): a Lua 5.1.5 state. Always used on the client thread.
 * Code is executed, not started and stopped: an execution ends by itself once it has nothing left to do
 * (no waiting threads, connections, UI, binds, commands or drawings), or when the user presses Clear.
 * Changes it made to the game (speed, hitboxes, x-ray...) stay until code or "Reset game" undoes them.
 */
public final class LuaScript {
    public enum Status { RUNNING, FINISHED, CLEARED, ERROR }

    /** Max time a script may run inside one call before it is stopped. */
    static final long BUDGET_NANOS = 100_000_000L;
    static final int MEMORY_LIMIT_KB = 64 * 1024;
    static final String KILL_MARK = "luancher:stop";

    public final String name;
    public final Path file;
    public final boolean console;

    Lua lua;
    private int dispatchRef = -1;
    private Status status = Status.FINISHED;
    private static int nextExecution = 1;
    /** Execution number, shown in the panel and the console ("hello.lua #3"). */
    public final int execution;
    private int idleChecks;
    private String lastError;
    private long deadline;
    private boolean overBudget;
    private long cpuNanosWindow;
    private double cpuMsPerTick;
    private int tickCounter;
    private final ArrayDeque<Object[]> events = new ArrayDeque<>();

    final Map<String, HudText> hud = new LinkedHashMap<>();
    final Set<Integer> watchedKeys = new HashSet<>();
    final Set<Integer> pressedKeys = new HashSet<>();
    /** UserInputService: report every key, not only watched ones. */
    boolean watchAllKeys;

    public record HudText(String text, int x, int y, int color) {}

    public LuaScript(String name, Path file, boolean console) {
        this.name = name;
        this.file = file;
        this.console = console;
        this.execution = console ? 0 : nextExecution++;
    }

    public Status status() { return status; }
    public String lastError() { return lastError; }
    public double cpuMsPerTick() { return cpuMsPerTick; }
    public boolean isRunning() { return status == Status.RUNNING; }

    public boolean start() {
        if (isRunning()) return true;
        lastError = null;
        overBudget = false;
        events.clear();
        try {
            String source = console ? "" : Files.readString(file, StandardCharsets.UTF_8);
            if (!source.isEmpty() && source.charAt(0) == '﻿') source = source.substring(1);
            if (!console && ScriptKinds.isPython(name)) {
                // PyCode: Python is translated to Lua (same line numbers), then runs like any script
                if (!Addons.enabled("pycode")) {
                    fail("This is a Python script. Turn on the PyCode addon in the launcher (Addons tab) to run .py files.");
                    return false;
                }
                try {
                    source = PyTranspiler.toLua(source);
                } catch (PyTranspiler.PyError e) {
                    fail(name + ":" + e.line + ": " + e.getMessage());
                    return false;
                }
            }
            lua = new Lua51();
            for (String lib : List.of("string", "table", "math", "coroutine", "os", "debug")) lua.openLibrary(lib);
            loadPrelude(source);
            status = Status.RUNNING;
            return true;
        } catch (IOException e) {
            fail("Could not read the file: " + e.getMessage());
        } catch (LuaException e) {
            fail(clean(e.getMessage()));
        } catch (Throwable e) {
            fail("Could not start Lua: " + e);
        }
        return false;
    }

    private void loadPrelude(String source) throws IOException, LuaException {
        byte[] prelude;
        try (InputStream in = LuaScript.class.getResourceAsStream("/assets/luancher/lua/prelude.lua")) {
            if (in == null) throw new IOException("prelude.lua is missing from the mod");
            prelude = in.readAllBytes();
        }
        ByteBuffer buffer = ByteBuffer.allocateDirect(prelude.length);
        buffer.put(prelude).flip();
        lua.load(buffer, "=luancher");
        LuaApi.pushNatives(this, lua);
        lua.push(source);
        lua.push(name);
        lua.push(console);
        beginBudget();
        try {
            lua.pCall(4, 1);
        } finally {
            endBudget();
        }
        dispatchRef = lua.ref();
    }

    /** Queues an event; delivered on the next tick. */
    public void queue(String event, Object... args) {
        if (!isRunning()) return;
        Object[] entry = new Object[args.length + 1];
        entry[0] = event;
        System.arraycopy(args, 0, entry, 1, args.length);
        if (events.size() < 512) events.addLast(entry);
    }

    public void tick() {
        if (!isRunning()) return;
        long before = cpuNanosWindow;
        while (isRunning() && !events.isEmpty()) call(events.pollFirst());
        if (isRunning()) call(new Object[]{"tick"});
        if (!console && isRunning() && ++idleChecks >= 10) {
            idleChecks = 0;
            if (!busy()) finish();
        }
        if (++tickCounter >= 20) {
            cpuMsPerTick = cpuNanosWindow / 20.0 / 1_000_000.0;
            cpuNanosWindow = 0;
            tickCounter = 0;
        }
    }

    /** Runs code typed in the F9 console. */
    public void eval(String code) {
        if (!isRunning() && !start()) return;
        call(new Object[]{"eval", code});
    }

    /** Returned by callSync when the script is busy running its own code (it is never re-entered). */
    static final Object SYNC_BUSY = new Object();
    private int depth;

    /**
     * Calls a synchronous handler (dispatch "sync", kind, ...) and returns its single result: Boolean, String,
     * Double, null for nil. Used by hooks, which must answer before the game goes on.
     */
    Object callSync(String kind, Object... args) {
        if (!isRunning() || depth > 0 || lua == null) return SYNC_BUSY;
        depth++;
        running++;
        long savedDeadline = deadline;
        boolean nested = savedDeadline != Long.MAX_VALUE;
        if (!nested) beginBudget();
        try {
            lua.refGet(dispatchRef);
            lua.push("sync");
            lua.push(kind);
            for (Object a : args) LuaApi.pushValue(lua, a);
            lua.pCall(args.length + 2, 1);
            Object r;
            switch (lua.type(-1)) {
                case BOOLEAN -> r = lua.toBoolean(-1);
                case STRING -> r = lua.toString(-1);
                case NUMBER -> r = lua.toNumber(-1);
                default -> r = null;
            }
            lua.pop(1);
            return r;
        } catch (LuaException e) {
            if (overBudget) fail("A hook ran too long (more than " + BUDGET_NANOS / 1_000_000 + " ms). Hooks must be quick and cannot wait().");
            else LuaLog.error(name, clean(e.getMessage() == null ? "" : e.getMessage()));
            return null;
        } catch (Throwable e) {
            LuaLog.error(name, "Hook error: " + e);
            return null;
        } finally {
            if (!nested) endBudget();
            depth--;
            running--;
        }
    }

    /** How many script calls are running right now (any script). */
    static int running;

    private void call(Object[] args) {
        depth++;
        running++;
        try { call0(args); } finally { depth--; running--; }
    }

    private void call0(Object[] args) {
        lua.refGet(dispatchRef);
        for (Object a : args) LuaApi.pushValue(lua, a);
        beginBudget();
        try {
            lua.pCall(args.length, 0);
        } catch (LuaException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (overBudget) {
                fail("The script ran too long in one tick (more than " + BUDGET_NANOS / 1_000_000 + " ms) or used more than "
                    + MEMORY_LIMIT_KB / 1024 + " MB of memory. Use wait() in long loops.");
            } else if (msg.contains(KILL_MARK)) {
                fail("The script went over the memory limit (" + MEMORY_LIMIT_KB / 1024 + " MB)");
            } else {
                LuaLog.error(name, clean(msg));
            }
        } catch (Throwable e) {
            fail("Internal error: " + e);
        } finally {
            endBudget();
        }
    }

    private void beginBudget() {
        deadline = System.nanoTime() + BUDGET_NANOS;
        overBudget = false;
    }

    private void endBudget() {
        cpuNanosWindow += Math.max(0, System.nanoTime() - (deadline - BUDGET_NANOS));
        deadline = Long.MAX_VALUE;
    }

    /** Time spent in a slow native call (JavaService) does not count against the 100 ms budget. */
    void excludeFromBudget(long nanos) {
        if (deadline != Long.MAX_VALUE) deadline += nanos;
    }

    /** Called from the Lua hook every 2000 instructions. */
    boolean checkBudget() {
        if (System.nanoTime() > deadline) overBudget = true;
        return overBudget;
    }

    /** True while the script still has something that can run later: threads, connections, UI, binds, drawings... */
    boolean busy() {
        if (!hud.isEmpty() || ServicesApi.ownsResources(this)) return true;
        if (lua == null) return false;
        lua.refGet(dispatchRef);
        lua.push("busy");
        beginBudget();
        try {
            lua.pCall(1, 1);
            boolean b = lua.toBoolean(-1);
            lua.pop(1);
            return b;
        } catch (Throwable e) {
            return true;
        } finally {
            endBudget();
        }
    }

    private void fail(String message) {
        lastError = message;
        LuaLog.error(name, message);
        shutdown();
        status = Status.ERROR;
    }

    /** The code finished and nothing of it can run any more: the Lua state is closed, game changes stay. */
    void finish() {
        if (!isRunning()) return;
        closeLua();
        status = Status.FINISHED;
    }

    /** Clear: stops the code at once and removes what it created (UI, binds, commands, drawings, held keys). */
    public void kill(String reason) {
        if (!isRunning()) return;
        if (reason != null) LuaLog.info(name, reason);
        shutdown();
        status = Status.CLEARED;
    }

    private void shutdown() {
        Controls.releaseOwnedBy(this);
        ScriptGui.removeOwnedBy(this);
        ServicesApi.releaseCode(this);
        closeLua();
    }

    private void closeLua() {
        watchAllKeys = false;
        hud.clear();
        watchedKeys.clear();
        pressedKeys.clear();
        events.clear();
        Lua old = lua;
        lua = null;
        dispatchRef = -1;
        if (old != null) {
            try { old.close(); } catch (Throwable ignored) { }
        }
    }

    static String clean(String msg) {
        if (msg == null) return "unknown error";
        return msg.replace("java.lang.RuntimeException: ", "").replace("\0" + KILL_MARK, "stopped").replace("\1" + KILL_MARK, "stopped").trim();
    }
}
