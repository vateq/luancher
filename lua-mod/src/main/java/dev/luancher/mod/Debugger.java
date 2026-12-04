package dev.luancher.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * Breakpoints for scripts, set from the launcher (bridge) or VS Code. A script that reaches a breakpoint stops on
 * that line: the game waits (like any debugger) until the launcher says continue, step or stop. The launcher reads
 * the line, the variables and the call stack meanwhile. The bridge calls here from its own thread, never the game's.
 */
final class Debugger {
    private Debugger() {}

    /** script name -> lines with a breakpoint */
    static final Map<String, Set<Integer>> BREAKPOINTS = new ConcurrentHashMap<>();
    /** bumped on every change, so running scripts pick up new breakpoints */
    static final AtomicInteger VERSION = new AtomicInteger();
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final long MAX_PAUSE_NANOS = 10L * 60 * 1_000_000_000L;

    private static volatile Map<String, Object> paused;
    private static volatile String command;

    static void setBreakpoints(String script, List<Integer> lines) {
        if (lines == null || lines.isEmpty()) BREAKPOINTS.remove(script);
        else BREAKPOINTS.put(script, ConcurrentHashMap.newKeySet());
        if (lines != null && !lines.isEmpty()) BREAKPOINTS.get(script).addAll(lines);
        VERSION.incrementAndGet();
    }

    static void clearAll() {
        BREAKPOINTS.clear();
        VERSION.incrementAndGet();
        command = "continue";
    }

    static Map<String, Object> state() {
        Map<String, Object> p = paused;
        if (p == null) return Map.of("paused", false);
        return p;
    }

    /** continue, step or stop; only does something while a script is paused */
    static boolean command(String cmd) {
        if (paused == null) return false;
        paused = null;          // answered: the state reads "not paused" at once, before the game thread wakes up
        command = cmd;
        return true;
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("debugVersion", (sc, l) -> of((double) VERSION.get()));
        n.put("debugLines", (sc, l) -> {
            Set<Integer> lines = BREAKPOINTS.get(sc.name);
            if (lines == null || sc.console) return LuaApi.NIL;
            List<Object> t = new ArrayList<>();
            for (int line : lines) t.add((double) line);
            return of(t);
        });
        // debugPause(line, vars, stack): blocks the game until the launcher answers; returns the command.
        // vars: "scope\u001fname\u001ftype\u001fvalue" records split by \u001e; stack: "function:line" split by \u001e.
        n.put("debugPause", (sc, l) -> {
            if (sc.console) return of("continue");
            int line = (int) l.toNumber(1);
            List<Object> vars = new ArrayList<>();
            for (String rec : str(l, 2).split("\u001e")) {
                if (rec.isEmpty()) continue;
                String[] f = rec.split("\u001f", 4);
                if (f.length < 4) continue;
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("scope", f[0]); v.put("name", f[1]); v.put("type", f[2]); v.put("value", f[3]);
                vars.add(v);
            }
            List<Object> stack = new ArrayList<>();
            for (String fr : str(l, 3).split("\u001e")) if (!fr.isEmpty()) stack.add(fr);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("paused", true);
            p.put("script", sc.name);
            p.put("line", line);
            p.put("variables", vars);
            p.put("stack", stack);
            p.put("id", SEQ.incrementAndGet());
            command = null;
            paused = p;
            LuaLog.add(LuaLog.Level.INFO, sc.name, "Paused at line " + line + " (breakpoint). Continue in the launcher.");
            long start = System.nanoTime();
            String cmd;
            try {
                while ((cmd = command) == null) {
                    if (System.nanoTime() - start > MAX_PAUSE_NANOS) { cmd = "continue"; break; }
                    try { Thread.sleep(15); } catch (InterruptedException e) { cmd = "continue"; break; }
                }
            } finally {
                if (paused == p) paused = null;
                command = null;
                sc.excludeFromBudget(System.nanoTime() - start);
            }
            return of(cmd);
        });
        n.put("debugClear", (sc, l) -> { setBreakpoints(sc.name, null); return NONE; });
    }
}
