package dev.luancher.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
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
    /** Immutable snapshots. Only an external reconfiguration starts a new history. */
    record Points(Set<Integer> lines, Map<Integer, BreakpointCondition> conditions, Object history) {
        private static final Points EMPTY = new Points(Set.of(), Map.of(), new Object());

        // One-based inclusive rows. An edit replaces the boundaries between first and last with added newlines.
        Points edit(int first, int last, int added, boolean keepPrefix, boolean keepSuffix) {
            if (lines.isEmpty() || (first == last && added == 0)) return this;
            var moved = new java.util.HashSet<Integer>();
            var predicates = new LinkedHashMap<Integer, BreakpointCondition>();
            for (int line : lines) {
                int next;
                if (line < first) next = line;
                else if (line > last) next = line + added - (last - first);
                else if (line == first && keepPrefix) next = first;
                else if (line == last && keepSuffix) {
                    // When joining two marked statements, the first surviving statement owns the row.
                    if (added == 0 && keepPrefix && lines.contains(first)) continue;
                    next = first + added;
                } else continue;
                moved.add(next);
                if (conditions.containsKey(line)) predicates.put(next, conditions.get(line));
            }
            if (lines.equals(moved) && conditions.equals(predicates)) return this;
            return new Points(Set.copyOf(moved), Map.copyOf(predicates), history);
        }
    }

    static Points points(String script) { return BREAKPOINTS.getOrDefault(script, Points.EMPTY); }

    /** Publish only after a successful file write. A more recent bridge configuration always wins. */
    static synchronized void publish(String script, Points expected, Points draft) {
        if (expected == draft || draft.history != expected.history || points(script) != expected) return;
        BREAKPOINTS.put(script, draft);
        VERSION.incrementAndGet();
    }
    private static final Map<String, Points> BREAKPOINTS = new ConcurrentHashMap<>();
    /** bumped on every change, so running scripts pick up new breakpoints */
    static final AtomicInteger VERSION = new AtomicInteger();
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final long MAX_PAUSE_NANOS = 10L * 60 * 1_000_000_000L;

    private static volatile Map<String, Object> paused;
    private static volatile String command;

    static synchronized int configure(String script, JsonArray lines) {
        var selected = new java.util.HashSet<Integer>();
        var conditions = new LinkedHashMap<Integer, BreakpointCondition>();
        if (lines != null) for (var entry : lines) {
            var object = entry.isJsonObject() ? entry.getAsJsonObject() : null;
            var raw = object == null ? entry : object.get("line");
            if (raw == null || !raw.isJsonPrimitive() || !raw.getAsString().matches("[1-9][0-9]{0,8}"))
                throw new IllegalArgumentException("Expected a positive breakpoint line");
            int line = raw.getAsInt();
            selected.add(line);
            String condition = object == null || !object.has("condition") ? "" : object.get("condition").getAsString();
            if (condition.isBlank()) conditions.remove(line);
            else conditions.put(line, BreakpointCondition.parse(condition));
        }
        if (selected.isEmpty()) BREAKPOINTS.remove(script);
        else BREAKPOINTS.put(script, new Points(Set.copyOf(selected), Map.copyOf(conditions), new Object()));
        VERSION.incrementAndGet();
        return selected.size();
    }

    static synchronized void clearAll() {
        BREAKPOINTS.clear();
        VERSION.incrementAndGet();
        command("continue");
    }

    static Map<String, Object> state() {
        Map<String, Object> p = paused;
        if (p == null) return Map.of("paused", false);
        return p;
    }

    /** continue, step or stop; only does something while a script is paused */
    static synchronized boolean command(String cmd) {
        if (paused == null || !Set.of("step", "stop", "continue").contains(cmd)) return false;
        paused = null;          // answered: the state reads "not paused" at once, before the game thread wakes up
        command = cmd;
        Debugger.class.notifyAll();
        return true;
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("debugVersion", (sc, l) -> of((double) VERSION.get()));
        n.put("debugLines", (sc, l) -> {
            var points = BREAKPOINTS.get(sc.name);
            if (points == null || points.lines.isEmpty() || sc.console) return LuaApi.NIL;
            List<Object> t = new ArrayList<>();
            for (int line : points.lines) t.add((double) line);
            return of(t);
        });
        // debugPause(line, vars, stack): blocks the game until the launcher answers; returns the command.
        // vars: "scope\u001fname\u001ftype\u001fvalue" records split by \u001e; stack: "function:line" split by \u001e.
        n.put("debugPause", (sc, l) -> {
            if (sc.console) return of("continue");
            int line = (int) l.toNumber(1);
            var points = BREAKPOINTS.get(sc.name);
            boolean stepping = sc.debugStepping;
            sc.debugStepping = false;
            if (!stepping && (points == null || !points.lines.contains(line))) return of("continue");
            List<Map<String, Object>> vars = new ArrayList<>();
            for (String rec : str(l, 2).split("\u001e")) {
                if (rec.isEmpty()) continue;
                String[] f = rec.split("\u001f", 4);
                if (f.length < 4) continue;
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("scope", f[0]); v.put("name", f[1]); v.put("type", f[2]); v.put("value", f[3]);
                vars.add(v);
            }
            if (!stepping && points.conditions.containsKey(line) && !points.conditions.get(line).matches(vars))
                return of("continue");
            List<Object> stack = new ArrayList<>();
            for (String fr : str(l, 3).split("\u001e")) if (!fr.isEmpty()) stack.add(fr);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("paused", true);
            p.put("script", sc.name);
            p.put("line", line);
            p.put("variables", vars);
            p.put("stack", stack);
            p.put("id", SEQ.incrementAndGet());
            LuaLog.add(LuaLog.Level.INFO, sc.name, "Paused at line " + line + " (breakpoint). Continue in the launcher.");
            long start = System.nanoTime();
            synchronized (Debugger.class) {
                if (!stepping && points != BREAKPOINTS.get(sc.name)) return of("continue");
                command = null;
                paused = p;
                try {
                    while (command == null) {
                        long left = MAX_PAUSE_NANOS - (System.nanoTime() - start);
                        if (left <= 0) return of("continue");
                        Debugger.class.wait(Math.max(1, left / 1_000_000L));
                    }
                    sc.debugStepping = command.equals("step");
                    sc.debuggerStopped = command.equals("stop");
                    return of(command);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return of("continue");
                } finally {
                    paused = null;
                    command = null;
                    long blocked = System.nanoTime() - start;
                    sc.excludeFromBudget(blocked);
                    if (sc.profile != null) sc.profile.pause(blocked);
                }
            }
        });
        n.put("debugClear", (sc, l) -> { configure(sc.name, null); return NONE; });
    }
}
