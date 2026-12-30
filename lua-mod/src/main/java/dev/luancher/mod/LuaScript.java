package dev.luancher.mod;

import party.iroiro.luajava.Lua;
import party.iroiro.luajava.LuaException;
import party.iroiro.luajava.lua51.Lua51;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * One execution of a script file (or the F9 console): a Lua 5.1.5 state. Always used on the client thread.
 * Code is executed, not started and stopped: an execution ends by itself once it has nothing left to do
 * (no waiting threads, connections, UI, binds, commands or drawings), or when the user presses Clear.
 * Changes made by a finished execution stay until code or Clear undoes them.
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
    int memoryRef = -1;
    ScriptDiagnostics profile;
    private Status status = Status.FINISHED;
    private static int nextExecution = 1;
    // The F9 console reuses the same Java object after Clear. Tag each new Lua state,
    // including the console, before it can receive events from background jobs.
    static volatile long latestRun;
    long runId;
    /** Execution number, shown in the panel and the console ("hello.lua #3"). */
    public final int execution;
    final long logStart = LuaLog.sequence();
    private int idleChecks;
    private String lastError;
    private boolean diagnostic;
    enum ErrorKind { MAIN, CALLBACK, CONSOLE, LOG }
    private ErrorKind errorKind;
    private boolean taskFailed;
    private boolean evaluating;
    private LinkedHashMap<String, Long> callbackRows;
    private long errorCount;
    private int errorLine = -1;
    boolean debuggerStopped, debugStepping;
    boolean hasModHandles;
    JavaExec.Code javaCode;
    private boolean closeRequested;
    private long loadAllowance;
    private long deadline = Long.MAX_VALUE;
    private long sampledAt, usedNanos;
    private boolean wallFallback;
    private static final LongSupplier THREAD_CPU = threadClock();
    private boolean overBudget;
    private long cpuNanosWindow;
    private double cpuMsPerTick;
    private int tickCounter;
    private static final int EVENT_LIMIT = 512;
    private long eventsDropped;
    private final ArrayDeque<Object[]> events = new ArrayDeque<>();

    final Map<String, HudText> hud = new LinkedHashMap<>();
    private final Map<Integer, Integer> keyWatches = new LinkedHashMap<>();
    final Set<Integer> watchedKeys = keyWatches.keySet();
    final Set<Integer> pressedKeys = new HashSet<>();
    /** UserInputService: report every key, not only watched ones. */
    boolean watchAllKeys;

    void watchKey(int code, boolean enabled) {
        if (enabled) keyWatches.merge(code, 1, Integer::sum);
        else {
            keyWatches.computeIfPresent(code, (key, count) -> count == 1 ? null : count - 1);
            if (!watchAllKeys && !watchedKeys.contains(code)) pressedKeys.remove(code);
        }
    }

    void watchAll(boolean enabled) {
        watchAllKeys = enabled;
        if (!enabled) pressedKeys.retainAll(watchedKeys);
    }

    // Older services.lua builds rely on implicit delivery. New builds opt into listener-driven delivery.
    private int signals = Signal.ALL;

    enum Signal {
        target, blocktarget, menu;
        static final int ALL = (1 << values().length) - 1;

        static Signal parse(String key) {
            return switch (key) {
                case "target" -> target;
                case "blocktarget" -> blocktarget;
                case "menu" -> menu;
                default -> throw new IllegalArgumentException("Expected target, blocktarget or menu");
            };
        }
    }

    void signal(Signal signal, boolean enabled) {
        int bit = 1 << signal.ordinal();
        if (enabled) signals |= bit;
        else signals &= ~bit;
    }

    boolean listening(Signal signal) {
        return isRunning() && (signals & (1 << signal.ordinal())) != 0;
    }

    public record HudText(String text, int x, int y, int color) {}

    public LuaScript(String name, Path file, boolean console) {
        this.name = name;
        this.file = file;
        this.console = console;
        this.execution = console ? 0 : nextExecution++;
    }

    public Status status() { return status; }
    public String lastError() { return lastError; }
    int errorLine() { return errorLine; }

    /** The scheduler reports coroutine failures via native.log, including the user frame in the traceback. */
    ErrorKind errorKind() { return errorKind; }
    long errorCount() { return errorCount; }

    private void recordError(String message) {
        errorCount = message == null ? 0 : 1;
        errorKind = message == null ? null : status == Status.ERROR ? ErrorKind.MAIN
            : evaluating ? ErrorKind.CONSOLE : ErrorKind.CALLBACK;
        lastError = message == null ? null : message.substring(0, Math.min(65536, message.length()));
        errorLine = sourceLine(name, lastError);
    }

    // prelude.report marks the main coroutine even after a yield. A user log.error() has three arguments.
    void reported(String message, boolean main, boolean explicit) {
        if (!explicit) message = explainFailure(message);
        if (!main && !explicit && !evaluating) {
            callbackError(message);
            return;
        }
        recordError(message);
        if (main && !console) {
            errorKind = ErrorKind.MAIN;
            taskFailed = true;
        } else if (explicit) errorKind = ErrorKind.LOG;
        emitError(message);
    }

    // Keep the full trace for the bridge and Copy. Only the first line is shown in the editor.
    private String explainFailure(String message) {
        int end = message.indexOf('\n');
        String first = end < 0 ? message : message.substring(0, end);
        if (first.length() > 512) return message;
        // Hooks can prefix the file location with e.g. "HookPacket(attack): ".
        int start = first.indexOf(": ", Math.max(0, first.indexOf(name + ":")));
        if (start < 0 && end >= 0) {
            int line = sourceLine(name, message);
            if (line >= 0) return name + ":" + (line + 1) + ": " + message;
        }
        String cause = first.substring(start < 0 ? 0 : start + 2);
        String hint;
        boolean python = ScriptKinds.isPython(name);
        if (cause.startsWith("attempt to index local 'self'") && !python) {
            int frame = message.indexOf(": in ", first.length());
            String method = "method";
            if (frame >= 0) {
                int from = frame + 5, to = message.indexOf('\n', from);
                String label = message.substring(from, to < 0 ? message.length() : to);
                if (label.matches("[a-zA-Z_][a-zA-Z_0-9]*")) method = label;
            }
            hint = "Use object:" + method + "(...) to pass self.";
        } else if (cause.startsWith("'NoneType' object has no attribute") ||
                   cause.startsWith("attempt to ") && cause.contains("nil value") && !cause.startsWith("attempt to call")) {
            int detail = first.indexOf(" (the value is None");
            if (python && detail > 0) first = first.substring(0, detail);
            hint = python ? "Check for None before using this value." : "Check for nil before using this value.";
        } else if (cause.startsWith("attempt to call") && cause.contains("nil value") ||
                   cause.startsWith("'") && cause.contains("' object has no attribute '")) {
            hint = "Check the spelling and case of the name.";
        } else return message;
        return first + ". " + hint + (end < 0 ? "" : message.substring(end));
    }

    private long emitError(String message) {
        return diagnostic ? LuaLog.local(LuaLog.Level.ERROR, name, message)
            : LuaLog.publish(LuaLog.Level.ERROR, name, message);
    }

    private void callbackError(String message) {
        // Keep only a few recent tracebacks per execution. Never retain the Lua state in the log.
        if (callbackRows == null) callbackRows = new LinkedHashMap<>(8, .75f, true);
        Long row = callbackRows.get(message);
        long count = row == null ? 0 : LuaLog.repeat(row);
        if (count == 0) {
            recordError(message);
            long first = emitError(message);
            if (isRunning() && message.length() <= 65536) {
                callbackRows.put(message, first);
                if (callbackRows.size() > 8) callbackRows.pollFirstEntry();
            }
        } else {
            if (errorKind != ErrorKind.CALLBACK || !message.equals(lastError)) recordError(message);
            errorCount = count;
        }
    }

    static int sourceLine(String name, String message) {
        if (message == null || name == null || name.isEmpty()) return -1;
        String prefix = name + ":";
        for (int pos = message.indexOf(prefix); pos >= 0; pos = message.indexOf(prefix, pos + 1)) {
            // A module such as libraries/test.lua must not move the caret in test.lua.
            if (pos > 0 && !Character.isWhitespace(message.charAt(pos - 1))) continue;
            int from = pos + prefix.length(), to = from;
            while (to < message.length() && message.charAt(to) >= '0' && message.charAt(to) <= '9') to++;
            if (to > from && to - from <= 9 && to < message.length() && message.charAt(to) == ':')
                return Integer.parseInt(message, from, to, 10) - 1;
        }
        return -1;
    }

    private void logError(String message) {
        if (isRunning() && !evaluating) callbackError(message);
        else {
            recordError(message);
            emitError(message);
        }
    }

    public double cpuMsPerTick() { return cpuMsPerTick; }
    public boolean isRunning() { return status == Status.RUNNING; }
    boolean isClosing() { return closeRequested; }

    public boolean start() { return start(null); }

    /** Only the built-in, read-only SelfTest supplies an in-memory program. */
    boolean start(String embedded) {
        if (isRunning()) return true;
        diagnostic = embedded != null;
        recordError(null);
        taskFailed = false;
        debuggerStopped = debugStepping = false;
        closeRequested = false;
        idleChecks = tickCounter = 0;
        cpuMsPerTick = cpuNanosWindow = 0;
        overBudget = false;
        events.clear();
        eventsDropped = 0;
        signals = Signal.ALL;
        try {
            String source = embedded != null ? embedded : console ? "" : ScriptFiles.read(file);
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
            runId = ++latestRun; // starts are serialized on the client thread
            status = Status.RUNNING;
            return true;
        } catch (IOException e) {
            fail("Could not read the file: " + e.getMessage());
        } catch (LuaException e) {
            fail(overBudget ? "Loading the built-in Lua libraries exceeded one second"
                : e.getMessage() != null && e.getMessage().contains(KILL_MARK) ? "Lua library loading exceeded the memory limit"
                : clean(e.getMessage()));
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
        lua.getGlobal("collectgarbage");
        memoryRef = lua.ref();
        int install = ScriptDiagnostics.prepare(lua, profile);
        lua.load(buffer, "=luancher");
        LuaApi.pushNatives(this, lua);
        lua.push(source);
        lua.push(name);
        lua.push(console);
        // This call reads the built-in libraries and compiles source. No user body runs until tick().
        // Class loading, file IO and GC during a cold start must not consume a callback's 100 ms.
        beginBudget(1_000_000_000L);
        try {
            lua.pCall(4, 1);
        } finally {
            deadline = Long.MAX_VALUE;
        }
        dispatchRef = lua.ref();
        if (install >= 0) {
            lua.refGet(install);
            lua.pCall(0, 0);
            lua.unref(install);
        }
    }

    long eventsDropped() { return eventsDropped; }

    /** Queues an event; delivered on the next tick. */
    public void queue(String event, Object... args) {
        if (!isRunning()) return;
        if (events.size() >= EVENT_LIMIT) {
            if (++eventsDropped == 1) LuaLog.queueOverflow(name, EVENT_LIMIT);
            return;
        }
        Object[] entry = new Object[args.length + 1];
        entry[0] = event;
        System.arraycopy(args, 0, entry, 1, args.length);
        events.addLast(entry);
    }

    public void tick() {
        if (!isRunning()) return;
        // Events raised by an event handler belong to the next tick, even for recursive log hooks.
        int pending = events.size();
        while (isRunning() && pending-- > 0 && !events.isEmpty()) call(events.pollFirst());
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
        recordError(null);
        evaluating = true;
        try { call(new Object[]{"eval", code}); }
        finally { evaluating = false; }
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
        int base = lua.getTop();
        beginBudget();
        try {
            lua.refGet(dispatchRef);
            lua.push("sync");
            lua.push(kind);
            for (Object a : args) LuaApi.pushValue(lua, a);
            lua.pCall(args.length + 2, 1);
            // A synchronous hook can clear its execution before returning a cancellation or edits.
            if (!isRunning()) return null;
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
            if (!isRunning()) return null;
            if (debuggerStopped) kill("Stopped by debugger");
            else if (overBudget) fail(timeout(e.getMessage(), true));
            else if (String.valueOf(e.getMessage()).contains(KILL_MARK)) fail("Lua memory limit exceeded");
            else logError(clean(e.getMessage()));
            return null;
        } catch (Throwable e) {
            if (isRunning()) logError("Hook error: " + e);
            return null;
        } finally {
            endBudget();
            if (lua != null) lua.setTop(base);
            leaveCall();
        }
    }

    /** How many script calls are running right now (any script). */
    static int running;

    void renderFrame(double deltaSeconds) {
        // Rendering can also happen inside a loading screen opened by a synchronous Lua call.
        if (isRunning() && depth == 0 && !closeRequested) call(new Object[]{"renderframe", deltaSeconds});
    }

    private void call(Object[] args) {
        depth++;
        running++;
        try { call0(args); } finally { leaveCall(); }
    }

    private void leaveCall() {
        depth--;
        running--;
        if (depth == 0 && closeRequested) closeLua();
        // An error in the script body ends it, even if a model, binding or callback would keep busy() true.
        // Leave the native stack first, then roll back just this execution.
        else if (depth == 0 && taskFailed && !console && isRunning()) finish();
    }

    private void call0(Object[] args) {
        int base = lua.getTop();
        beginBudget();
        try {
            lua.refGet(dispatchRef);
            for (Object a : args) LuaApi.pushValue(lua, a);
            lua.pCall(args.length, 0);
        } catch (LuaException e) {
            if (taskFailed || !isRunning()) return; // already recorded, finish after leaving the Lua stack
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (debuggerStopped) {
                kill("Stopped by debugger");
            } else if (overBudget) {
                fail(timeout(msg, false));
            } else if (msg.contains(KILL_MARK)) {
                fail("The script went over the memory limit (" + MEMORY_LIMIT_KB / 1024 + " MB)");
            } else {
                logError(clean(msg));
            }
        } catch (Throwable e) {
            fail("Internal error: " + e);
        } finally {
            endBudget();
            if (lua != null) lua.setTop(base);
        }
    }

    private String timeout(String message, boolean sync) {
        String marker = KILL_MARK + ":";
        int at = message == null ? -1 : message.indexOf(marker);
        String where = name;
        if (at >= 0) {
            int from = at + marker.length(), end = from;
            while (end < message.length() && Character.isDigit(message.charAt(end))) end++;
            if (end > from) where += ":" + message.substring(from, end);
        }
        long ms = BUDGET_NANOS / 1_000_000;
        return where + ": " + (sync
            ? "A hook ran too long (more than " + ms + " ms). Hooks must be quick and cannot wait()."
            : "The script ran too long in one tick (more than " + ms + " ms). Use wait() in long loops.");
    }

    private static LongSupplier threadClock() {
        try {
            var bean = ManagementFactory.getThreadMXBean();
            if (bean.isCurrentThreadCpuTimeSupported() && bean.isThreadCpuTimeEnabled())
                return bean::getCurrentThreadCpuTime;
        } catch (LinkageError | RuntimeException ignored) { /* reduced runtime */ }
        return () -> -1L;
    }

    private void beginBudget() { beginBudget(BUDGET_NANOS); }

    private void beginBudget(long limit) {
        sampledAt = THREAD_CPU.getAsLong();
        wallFallback = sampledAt < 0;
        if (wallFallback) sampledAt = System.nanoTime();
        usedNanos = 0;
        deadline = limit;
        loadAllowance = 500_000_000L;
        overBudget = false;
    }

    // Hooks run every 2000 instructions. On a JVM without thread CPU accounting,
    // never let a single scheduler pause consume the whole allowance.
    private long sampleBudget() {
        long now = wallFallback ? System.nanoTime() : THREAD_CPU.getAsLong();
        if (!wallFallback && now < 0) {
            wallFallback = true;
            sampledAt = System.nanoTime();
            return 0;
        }
        long elapsed = Math.max(0, now - sampledAt);
        sampledAt = now;
        if (wallFallback) elapsed = Math.min(elapsed, 2_000_000L);
        usedNanos += elapsed;
        return elapsed;
    }

    private void endBudget() {
        sampleBudget();
        cpuNanosWindow += usedNanos;
        deadline = Long.MAX_VALUE;
    }

    /** Time spent in a slow native call (JavaService) does not count against the 100 ms budget. */
    void excludeFromBudget(long nanos) {
        // Existing callers report wall time. A blocked call must never buy
        // extra CPU time for the Lua code that follows it.
        if (deadline != Long.MAX_VALUE) {
            long elapsed = sampleBudget();
            usedNanos -= Math.min(elapsed, Math.max(0, nanos));
        }
    }

    /** Allow a cold import to decode an image without exempting an entire loop of Load / Unload calls. */
    void accountModelLoad(long nanos) {
        long allowed = Math.min(loadAllowance, nanos);
        excludeFromBudget(allowed);
        loadAllowance -= allowed;
    }

    /** Called from the Lua hook every 2000 instructions. */
    boolean checkBudget() {
        if (deadline != Long.MAX_VALUE) {
            sampleBudget();
            if (usedNanos >= deadline) overBudget = true;
        }
        return overBudget || debuggerStopped || closeRequested;
    }

    /** True while the script still has something that can run later: threads, connections, UI, binds, drawings... */
    boolean busy() {
        if (!hud.isEmpty() || ModelApi.owns(this)
            || ServicesApi.ownsResources(this)) return true;
        if (lua == null) return false;
        int base = lua.getTop();
        beginBudget();
        try {
            lua.refGet(dispatchRef);
            lua.push("busy");
            lua.pCall(1, 1);
            boolean b = lua.toBoolean(-1);
            lua.pop(1);
            return b;
        } catch (Throwable e) {
            fail("Could not check pending Lua tasks: " + clean(e.getMessage()));
            return false;
        } finally {
            endBudget();
            if (lua != null) lua.setTop(base);
        }
    }

    private void fail(String message) {
        status = Status.ERROR;
        try { logError(message); } finally { shutdown(); }
    }

    // A completed change becomes the new baseline. Retain only newer, still-running overrides.
    static <T> void preserve(LinkedHashMap<LuaScript, T> changes, LuaScript owner) {
        if (!changes.containsKey(owner)) return;
        var entry = changes.pollFirstEntry();
        while (entry.getKey() != owner) entry = changes.pollFirstEntry();
        changes.putFirst(null, entry.getValue());
    }

    /** The code finished and nothing of it can run any more: the Lua state is closed, game changes stay. */
    void finish() {
        if (!isRunning()) return;
        status = taskFailed ? Status.ERROR : Status.FINISHED;
        shutdown();
    }

    /** Clear: stops the code at once and removes what it created (UI, binds, commands, drawings, held keys). */
    public void kill(String reason) {
        if (!isRunning()) return;
        if (reason != null) LuaLog.info(name, reason);
        status = Status.CLEARED;
        shutdown();
    }

    private void shutdown() {
        try {
            cleanup(() -> ModelApi.end(this, status == Status.FINISHED));
            cleanup(() -> HudApi.end(this, status == Status.FINISHED));
            cleanup(() -> WorldEdits.end(this, status == Status.FINISHED));
            cleanup(() -> Hitboxes.end(this, status == Status.FINISHED));
            cleanup(() -> ClientPotions.end(this, status == Status.FINISHED));
            cleanup(() -> SilentLook.end(this, status == Status.FINISHED));
            // A one-shot script may end while its timed key press or camera move is still running.
            if (status != Status.FINISHED) {
                cleanup(() -> EntityData.releaseGlow(this));
                cleanup(() -> Controls.releaseOwnedBy(this));
                cleanup(() -> ActionApi.cancel(this));
                cleanup(() -> Ghost.reset(this));
                cleanup(() -> CameraMods.releaseOwnedBy(this));
                cleanup(() -> Movement.releaseOwnedBy(this));
                cleanup(() -> XRay.releaseOwnedBy(this));
                cleanup(() -> PlayerMods.releaseOwnedBy(this));
            } else {
                cleanup(() -> EntityData.finishGlow(this));
                cleanup(() -> Ghost.finish(this));
                cleanup(() -> Controls.endShot(this, true));
                cleanup(() -> CameraMods.end(this, true));
                cleanup(() -> XRay.finish(this));
            }
            cleanup(() -> ScriptGui.removeOwnedBy(this));
            cleanup(() -> ServicesApi.releaseCode(this));
        } finally {
            closeLua();
        }
    }

    private void cleanup(Runnable action) {
        try { action.run(); }
        catch (Throwable failure) { ClientFeature.CLEANUP.fail(failure); }
    }

    private void closeLua() {
        // A callback can request Clear while the native Lua stack is still unwinding.
        if (depth > 0) { closeRequested = true; return; }
        closeRequested = false;
        callbackRows = null;
        cleanup(() -> WorldEvents.release(this));
        cleanup(() -> ClientViewApi.release(this));
        cleanup(() -> ParticleEvents.listen(this, false));
        if (status == Status.FINISHED) cleanup(() -> LocalEffects.finish(this));
        else cleanup(() -> LocalEffects.release(this));
        watchAllKeys = false;
        hud.clear();
        watchedKeys.clear();
        pressedKeys.clear();
        events.clear();
        if (profile != null && lua != null && status == Status.FINISHED)
            cleanup(() -> ScriptDiagnostics.memory(this, lua));
        if (status == Status.CLEARED) profile = null;
        memoryRef = -1;
        Lua old = lua;
        lua = null;
        dispatchRef = -1;
        if (old != null) cleanup(old::close);
        javaCode = null;
        cleanup(() -> ModsApi.release(this));
    }

    static String clean(String msg) {
        if (msg == null) return "unknown error";
        return msg.replace("java.lang.RuntimeException: ", "").replace("\0" + KILL_MARK, "stopped").replace("\1" + KILL_MARK, "stopped").trim();
    }
}
