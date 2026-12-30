package dev.luancher.mod;

import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** The real Lua 5.1 scheduler, line hooks and suspended threads. No bridge socket or real input. */
final class DiagnosticsChecks {
    static void run() throws Exception {
        Path file = Files.createTempFile(Path.of("."), "diagnostics-", ".lua");
        try {
            var result = EditorSearch.replaceAll("Ab.aB\nAB.", "ab", "$1\\");
            check(result.text().equals("$1\\.$1\\\n$1\\.") && result.count() == 3, "literal replacement");
            check(EditorSearch.replaceAll("aaa", "aa", "").text().equals("a"), "non-overlapping deletion");
            check(EditorSearch.replaceAll("hello", "", "a").count() == 0, "empty query");
            try {
                EditorSearch.replaceAll("a".repeat(100000), "a", "x".repeat(160));
                throw new AssertionError("unbounded replacement");
            } catch (IllegalArgumentException expected) { }
            var plain = start(file, "local x = 1", false);
            plain.tick();
            check(plain.profile == null && ScriptDiagnostics.memory(plain, plain.lua) > 0, "on-demand memory");
            // Test the actual native boundary inside a coroutine, not just Java's snapshot reader.
            var lua = plain.lua;
            LuaApi.pushNatives(plain, lua);
            lua.setGlobal("testNative");
            lua.run("""
                local co = coroutine.create(function()
                  local ok, p = testNative.scriptProfile()
                  assert(ok and not p.Enabled and p.MemoryKiB > 0 and p.Name == 'run.lua')
                  assert(p.EventsDropped == 0 and #p.Callbacks == 0)
                end)
                assert(coroutine.resume(co))
                """);
            check(lua.getTop() == 0, "native memory leaked stack values");
            plain.kill(null);
            var measured = start(file, """
                local function waitForTick()
                  waitTicks(2)
                  local a,b,c = (function() return 1, nil, 3 end)()
                  assert(a == 1 and b == nil and c == 3)
                end
                spawn(waitForTick)
                spawn(waitForTick)
                """, true);
            for (int i = 0; i < 10; i++) measured.tick();
            check(measured.status() == LuaScript.Status.FINISHED, "measured: " + measured.lastError());
            var snap = ScriptDiagnostics.snapshot(measured, null);
            var rows = (List<?>) snap.get("Callbacks");
            check((double) snap.get("MemoryKiB") > 0 && rows.stream().anyMatch(v ->
                (long) ((Map<?, ?>) v).get("Resumes") == 4 && (double) ((Map<?, ?>) v).get("TotalMs") > 0),
                "callback resumes: " + snap);
            var signals = start(file, """
                local connection
                local n = 0
                connection = Services.RunService.Heartbeat:Connect(function()
                    n = n + 1
                    if n == 4 then connection:Disconnect() end
                end)
                """, true);
            for (int i = 0; i < 10; i++) signals.tick();
            var callbacks = (List<?>) ScriptDiagnostics.snapshot(signals, signals.lua).get("Callbacks");
            check(callbacks.stream().map(v -> (Map<?, ?>) v).anyMatch(row ->
                row.get("Callback").toString().startsWith("run.lua:3 #") && row.get("Resumes").equals(4L)),
                "profile did not aggregate the signal handler: " + callbacks);
            signals.kill(null);
            var deep = start(file, """
                local function recurse(n)
                    if n == 0 then waitTicks(1) error("deep error") end
                    local result = recurse(n - 1)
                    return result
                end
                spawn(recurse, 40)
                """, false);
            for (int i = 0; i < 10; i++) deep.tick();
            check(deep.status() == LuaScript.Status.FINISHED && deep.lastError().lines()
                .filter(s -> s.contains("run.lua:3:")).count() == 40, "truncated coroutine traceback");
            conditional(file);
        } finally {
            Debugger.clearAll();
            Files.deleteIfExists(file);
        }
        System.out.println("Diagnostics passed: memory, callbacks, resumed stack, conditional breakpoints and replace all");
    }

    private static LuaScript start(Path file, String source, boolean profile) throws Exception {
        Files.writeString(file, source);
        LuaScript sc = new LuaScript("run.lua", file, false);
        if (profile) sc.profile = new ScriptDiagnostics();
        check(sc.start(), "diagnostics start: " + sc.lastError());
        return sc;
    }

    private static void conditional(Path file) throws Exception {
        var vars = List.<Map<String, Object>>of(Map.of("name", "flag", "type", "boolean", "value", "false", "scope", "local"));
        check(BreakpointCondition.parse("not flag").matches(vars), "boolean");
        check(!BreakpointCondition.parse("missing ~= nil").matches(vars), "unknown variable");
        try { BreakpointCondition.parse("call()"); throw new AssertionError("expression executed"); }
        catch (IllegalArgumentException expected) { }
        Debugger.configure("run.lua", JsonParser.parseString("[{\"line\":3,\"condition\":\"i == 2\"}, 100]").getAsJsonArray());
        var sc = start(file, "local sum = 0\nfor i = 1,3 do\n  sum = sum + i\nend", true);
        var count = new AtomicInteger();
        var done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread client = Thread.ofPlatform().daemon().start(() -> {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!done.get() && System.nanoTime() < until) {
                if (Boolean.TRUE.equals(Debugger.state().get("paused")) && Debugger.command("continue")) count.incrementAndGet();
                java.util.concurrent.locks.LockSupport.parkNanos(100_000);
            }
            if (!done.get()) Debugger.clearAll();
        });
        try { sc.tick(); }
        finally { done.set(true); client.join(); Debugger.clearAll(); }
        check(count.get() == 1 && sc.lastError() == null, "wrong conditional breaks: " + count + ", " + sc.lastError());
        sc.kill(null);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
