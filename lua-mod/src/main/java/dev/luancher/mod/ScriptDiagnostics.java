package dev.luancher.mod;

import party.iroiro.luajava.JFunction;
import party.iroiro.luajava.Lua;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Private VM diagnostics. No debug library, timers or Java callbacks are exposed to user code. */
final class ScriptDiagnostics {
    private static final int LIMIT = 256;
    private static final class Sample {
        long count, total, longest;
    }
    private final Map<String, Sample> samples = new LinkedHashMap<>();
    private long paused;
    private double lastKiB;

    // Lua 5.1's debug.traceback omits the middle of deep stacks. Walk the failed thread while
    // it still owns its frames. Use only captured primitives after the sandbox hides debug.
    private static final String SETUP = """
        local info, original, kind = debug.getinfo, debug.traceback, type
        local concat, sub = table.concat, string.sub
        debug.traceback = function(co, msg, level)
          -- A synchronous hook's xpcall handler calls traceback(message, level) on the current stack.
          local thread = kind(co) == "thread"
          if not thread and kind(co) == "string" then
            level, msg = (msg or 1) + 1, co
          elseif not thread or kind(msg) ~= "string" then
            return original(co, msg, level)
          end
          local lines, size = {msg, "stack traceback:"}, #msg
          local i = level or 0
          while true do
            local f
            if thread then f = info(co, i, "Sln") else f = info(i, "Sln") end
            if not f then break end
            local src = f.short_src
            if sub(f.source,1,1) == "=" or sub(f.source,1,1) == "@" then src = sub(f.source,2,514) end
            local line = "    " .. src .. (f.currentline > 0 and ":" .. f.currentline or "") ..
              ": in " .. (f.name and f.name ~= "" and f.name or (f.what == "main" and "main chunk" or
                f.what == "tail" and "tail call" or "function at line " .. (f.linedefined or 0)))
            size = size + #line + 1
            if size > 65500 then lines[#lines+1] = "    ... (64 KiB trace limit)" break end
            lines[#lines+1], i = line, i+1
          end
          return concat(lines, "\\n")
        end
        local clock, sample = ...
        if not clock then return end
        local resume = coroutine.resume
        local labels = setmetatable({}, {__mode="k"})
        local functions = setmetatable({}, {__mode="k"})
        local serial = 0
        local function finish(label, start, ...)
          sample(label, clock() - start)
          return ...
        end
        coroutine.resume = function(co, ...)
          local label = labels[co]
          if not label then return resume(co, ...) end
          return finish(label, clock(), resume(co, ...))
        end
        -- Install after the sandbox's coroutine.create has installed its instruction guard.
        return function()
          local create = coroutine.create
          coroutine.create = function(fn)
            local co = create(fn)
            local label = functions[fn]
            if not label then
              local f = info(fn, "S")
              serial = serial + 1
              label = f.short_src .. ":" .. f.linedefined .. " #" .. serial
              functions[fn] = label
            end
            labels[co] = label
            return co
          end
        end
        """;

    static int prepare(Lua lua, ScriptDiagnostics profile) {
        byte[] source = SETUP.getBytes(StandardCharsets.UTF_8);
        lua.load(ByteBuffer.allocateDirect(source.length).put(source).flip(), "=diagnostics");
        if (profile == null) {
            lua.pCall(0, 0);
            return -1;
        }
        profile.samples.clear();
        profile.paused = 0;
        lua.push((JFunction) l -> { l.push((double) (System.nanoTime() - profile.paused)); return 1; });
        lua.push((JFunction) l -> {
            profile.sample(l.toString(1), (long) l.toNumber(2));
            return 0;
        });
        lua.pCall(2, 1);
        return lua.ref();
    }

    void pause(long nanos) { paused += nanos; }

    void sample(String name, long nanos) {
        if (samples.size() >= LIMIT && !samples.containsKey(name)) name = "(other callbacks)";
        Sample data = samples.computeIfAbsent(name, key -> new Sample());
        data.count++;
        data.total += Math.max(nanos, 0);
        data.longest = Math.max(data.longest, nanos);
    }

    static double memory(LuaScript sc, Lua state) {
        if (state == null || sc.memoryRef < 0) return sc.profile == null ? 0 : sc.profile.lastKiB;
        int top = state.getTop();
        try {
            state.refGet(sc.memoryRef);
            state.push("count");
            state.pCall(1, 1);
            double result = state.toNumber(-1);
            if (sc.profile != null) sc.profile.lastKiB = result;
            return result;
        } finally { state.setTop(top); }
    }

    private List<Map<String, Object>> rows() {
        var result = new ArrayList<Map<String, Object>>();
        samples.entrySet().stream().sorted(Comparator.comparingLong(e -> -e.getValue().total)).forEach(entry -> {
            var s = entry.getValue();
            result.add(Map.of("Callback", entry.getKey(), "Resumes", s.count,
                "TotalMs", s.total / 1e6, "MaxMs", s.longest / 1e6, "MeanMs", s.total / 1e6 / s.count));
        });
        return result;
    }

    static Map<String, Object> snapshot(LuaScript sc, Lua state) {
        return Map.of("Name", sc.name, "Execution", sc.execution, "Status", sc.status().name(),
            "Enabled", sc.profile != null, "MemoryKiB", memory(sc, state), "EventsDropped", sc.eventsDropped(),
            "Callbacks", sc.profile == null ? List.of() : sc.profile.rows());
    }

    static void print(LuaScript sc) {
        LuaLog.info(sc.name, String.format(Locale.ROOT, "#%d  Lua %.1f KiB  %s", sc.execution, memory(sc, sc.lua),
            sc.profile == null ? "Use Shift+F5 to profile callbacks" : "Callback times (inclusive)"));
        if (sc.profile == null) return;
        sc.profile.rows().stream().limit(12).forEach(r -> LuaLog.info(sc.name, String.format(Locale.ROOT,
            "%s  %d resumes  %.3f ms total  %.3f ms max", r.get("Callback"), r.get("Resumes"), r.get("TotalMs"), r.get("MaxMs"))));
    }
}
