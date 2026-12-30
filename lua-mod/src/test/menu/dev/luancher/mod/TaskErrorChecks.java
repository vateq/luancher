package dev.luancher.mod;

import java.util.List;
import java.util.Map;
import party.iroiro.luajava.JFunction;

import static dev.luancher.mod.ExecutionChecks.check;

/** Scheduler errors in real Lua states. All inputs are direct calls on the offline doubles. */
final class TaskErrorChecks {
    static void run() throws Exception {
        try (var env = new ScriptFixture()) {
            scheduler(env);
            synchronousStack();
            callbacks(env);
            activeBind(env);
            delayedMain(env);
            modules(env);
            languages(env);
            console();
            repeats(env);
        }
        System.out.println("Script errors passed: callbacks, wait, require, PyCode, blocks, F9 and GET /scripts");
    }

    private static void scheduler(ScriptFixture env) throws Exception {
        var failures = new java.util.ArrayList<String>();
        var paused = env.execute("paused.lua", """
            local function onTick()
                park()
                local sum = 0
                for i = 1, 20000 do sum = sum + i end
                assert(sum == 200010000)
                completed = true
            end
            Services.RunService.Heartbeat:Once(onTick)
            """);
        paused.lua.push((JFunction) l -> {
            try { Thread.sleep(180); } catch (InterruptedException e) { throw new AssertionError(e); }
            return 0;
        });
        paused.lua.setGlobal("park");
        paused.tick();
        if (!paused.isRunning() || paused.lastError() != null) failures.add("descheduled callback: " + paused.lastError());
        else paused.lua.run("assert(completed)");
        ScriptManager.clear();

        var spin = env.execute("spin.lua", "local i = 0\nwhile true do i = i + 1 end");
        long start = System.nanoTime();
        spin.tick();
        long ms = (System.nanoTime() - start) / 1_000_000;
        if (spin.status() != LuaScript.Status.ERROR || spin.errorLine() != 1 || !spin.lastError().contains("wait()")
            || spin.lastError().contains("memory")) failures.add("loop diagnosis: " + spin.lastError());
        System.out.println("Busy loop interrupted after " + ms + " ms wall time");
        var pySpin = env.execute("spin.mpy", "i = 0\nwhile True:\n    i += 1");
        pySpin.tick();
        if (pySpin.status() != LuaScript.Status.ERROR || pySpin.errorLine() < 1 ||
            !pySpin.lastError().contains("wait()")) failures.add("mPy loop: " + pySpin.lastError());

        for (String[] bad : List.of(
            new String[]{"nil.lua", "local target = nil\nprint(target.Name)", "check"},
            new String[]{"none.mpy", "target = None\nprint(target.Name)", "check"},
            new String[]{"none-call.mpy", "target = None\ntarget.GetName()", "check"},
            new String[]{"name.lua", "local ps = Services.PlayerService\nps.GetPositoin()", "spelling"},
            new String[]{"name.mpy", "ps = Services.PlayerService\nps.GetPositoin()", "spelling"},
            new String[]{"self.lua", "local obj = {}\nfunction obj:read() return self.v end\nobj.read()", ":read("}
        )) {
            var sc = env.execute(bad[0], bad[1]);
            sc.tick();
            String first = sc.lastError() == null ? "" : sc.lastError().split("\n", 2)[0];
            if (!first.startsWith(sc.name + ":2:") || !first.toLowerCase(java.util.Locale.ROOT).contains(bad[2])
                || first.length() > 125) failures.add(sc.name + " missing guidance: " + first);
        }

        var hook = env.execute("hook.lua", """
            hookfunction(Enum.Packet.Attack, function(packet)
                packet:Cancle()
            end)
            """);
        hook.tick();
        if (hook.callSync("packet", 1, 23, true, "attack") != null || !hook.isRunning() ||
            hook.errorLine() != 1 || !hook.lastError().contains("spelling"))
            failures.add("hook typo: " + hook.lastError());
        var blocking = env.execute("blocking.lua", """
            hookfunction(Enum.Packet.Attack, function(packet)
                pcall(function() while true do end end)
                packet:Cancel()
            end)
            """);
        blocking.tick();
        if (blocking.callSync("packet", 1, 23, true, "attack") != null || blocking.isRunning() ||
            blocking.errorLine() != 1 || !blocking.lastError().contains("cannot wait") || PacketHookApi.owns(blocking))
            failures.add("loop inside a protected hook: " + blocking.lastError());
        var broken = env.execute("startup.lua", """
            hookfunction(Enum.Packet.Attack, function(p) p:Cancel() end)
            Services.InstanceService.Create("TextButton")
            Services.BindService.CreateBind({bind="mouse1", bindstart=function() end})
            spawn(function() waitTicks(1) error("leftover") end)
            error(setmetatable({}, {__tostring=function() error("broken formatter") end}))
            """);
        broken.tick();
        if (broken.status() != LuaScript.Status.ERROR || broken.errorLine() != 4 || broken.lua != null
            || !broken.lastError().startsWith("startup.lua:5:") || !broken.watchedKeys.isEmpty()
            || PacketHookApi.owns(broken) || UiApi.owns(broken))
            failures.add("failed start " + broken.status() + ": " + broken.lastError());
        ScriptManager.clear();
        check(failures.isEmpty(), String.join("\n", failures));
    }

    private static void synchronousStack() {
        // Test the private diagnostic helper before the prelude hides debug from user scripts.
        try (var l = new party.iroiro.luajava.lua51.Lua51()) {
            for (String lib : List.of("debug", "string", "table")) l.openLibrary(lib);
            ScriptDiagnostics.prepare(l, null);
            l.run("""
                local function inner(n)
                    if n == 0 then error("sync failure", 0) end
                    return 1 + inner(n-1)
                end
                local ok, err = xpcall(function() inner(40) end, function(e)
                    return debug.traceback(e, 2)
                end)
                assert(not ok and err:match("^sync failure\\nstack traceback:"), err)
                local _, count = err:gsub(": in inner", "")
                assert(count >= 40, err)
                """);
        }
    }

    private static void callbacks(ScriptFixture env) throws Exception {
        var sc = env.execute("callbacks.lua", """
            Services.GhostService.SetName("survives")
            passes = 0
            Services.RunService.Heartbeat:Connect(function() passes = passes + 1 end)
            local button = Services.InstanceService.Create("TextButton")
            button.Activated:Connect(function() error("button failure") end)
            Services.ChatService.CreateCommand("example", function() error("command failure") end)
            Services.HookService.HookPacket("punch", function() error("packet failure") end)
            local bind = Services.BindService.CreateBind({bind="mouse1", bindstart=function() error("bind failure") end})
            bind:Trigger()
            once("later", function() waitTicks(1) error("signal failure") end)
            spawn(function() waitTicks(2) error("spawn failure") end)
            """);
        sc.tick();
        callback(sc, "bind failure", 8);
        sc.tick();
        sc.tick();
        callback(sc, "spawn failure", 11);
        sc.queue("later");
        sc.tick();
        callback(sc, "signal failure", 10);
        int id = (int) ResourceChecks.map(UiApi.class, "ELEMENTS").keySet().iterator().next();
        sc.queue("ui", id, "click", 1);
        sc.tick();
        callback(sc, "button failure", 5);
        sc.queue("chatcmd", "example", "arg");
        sc.tick();
        callback(sc, "command failure", 6);
        check(sc.callSync("packet", 1, 23, true, "punch") == null, "failed hook must pass through");
        callback(sc, "packet failure", 7);
        for (int i = 0; i < 10; i++) sc.tick();
        sc.lua.run("assert(passes >= 16)");
        check("survives".equals(Ghost.name) && PacketHookApi.owns(sc) && UiApi.owns(sc), "callback rolled back resources");
        var rows = (List<?>) ScriptFixture.route("GET", "/scripts");
        var row = rows.stream().map(o -> (Map<?, ?>) o).filter(m -> sc.name.equals(m.get("name"))).findFirst().orElseThrow();
        check(Boolean.TRUE.equals(row.get("running")) && row.get("executions").equals(1L), "bridge lost execution");
        var status = ScriptManager.scriptStatus(sc.name);
        check(status.get("lastStatus").equals("running") && status.get("errorKind").equals("callback")
            && status.get("errorLine").equals(7) && status.get("lastError").equals(sc.lastError())
            && CodeEditor.statusText(sc, 1).equals("Running with callback error"), "nonfatal diagnostics");
        ScriptManager.clear();
        check(Ghost.name == null && !PacketHookApi.owns(sc) && !UiApi.owns(sc), "Clear after callback");
    }

    private static void callback(LuaScript sc, String message, int line) {
        check(sc.isRunning() && sc.lastError() != null && sc.lastError().contains(message) && sc.errorLine() == line - 1,
            "callback " + message + ": " + sc.lastError() + " at " + sc.errorLine());
    }

    private static void activeBind(ScriptFixture env) throws Exception {
        var sc = env.execute("toggle.lua", """
            local bind = Services.BindService.CreateBind({bind="mouse1", bindtype=Enum.BindType.Toggle,
                whileactive=function() error("active failure") end})
            bind:SetActive(true)
            """);
        for (int i = 0; i < 50; i++) sc.tick();
        callback(sc, "active failure", 2);
        check(sc.errorCount() == 50, "active bind callback flood");
        ScriptManager.clear();
    }

    private static void delayedMain(ScriptFixture env) throws Exception {
        var sc = env.execute("delayed.lua", """
            Services.GhostService.SetName("pending")
            Services.RunService.Heartbeat:Connect(function() error("secondary error") end)
            wait(0.1)
            error("main error")
            """);
        sc.tick();
        callback(sc, "secondary error", 2);
        sc.tick();
        check(sc.isRunning() && "pending".equals(Ghost.name), "wait ended early");
        sc.tick();
        fatal(sc, "main error", 4);
        check(Ghost.name == null, "failed main kept name");
    }

    private static void modules(ScriptFixture env) throws Exception {
        env.write("problem.lua", "waitTicks(1)\nerror('module failure')");
        var main = env.execute("caller.lua", "Services.GhostService.SetName('module')\nlocal x = require('problem')");
        main.tick();
        check(main.isRunning(), "require did not yield");
        main.tick();
        fatal(main, "module failure", 2);
        check(main.lastError().contains("problem.lua:2") && Ghost.name == null, "module line and cleanup");
        var caught = env.execute("safe.lua", "local ok = pcall(require, 'problem')\nassert(not ok)");
        for (int i = 0; i < 10; i++) caught.tick();
        check(caught.status() == LuaScript.Status.FINISHED && caught.lastError() == null, "pcall escaped");
    }

    private static void languages(ScriptFixture env) throws Exception {
        var py = env.execute("bad.py", "x = 1\nmissingFunction()\n");
        py.tick();
        fatal(py, "missingFunction", 2);
        var assertion = env.execute("assertion.py", "x = 1\nassert False, 'py failure'\n");
        assertion.tick();
        fatal(assertion, "assertion.py:2", 2);
        var syntax = env.execute("bad.mpy", "x = 1\nif True:\n");
        check(syntax.status() == LuaScript.Status.ERROR && syntax.errorLine() == 1, "PyCode syntax: " + syntax.lastError());
        var blocks = env.execute("bad.blocks.lua", """
            -- bad.blocks.lua: made with ScratchCode blocks in Luancher
            -- Edit the blocks there.

            error("block failure")

            --[==[SCRATCHCODE
            {"blocks":{"languageVersion":0,"blocks":[]}}
            ]==]
            """);
        blocks.tick();
        fatal(blocks, "block failure", 4);
        check(CodeEditor.errorSummary(blocks).equals("Lua line 4 (F9)  block failure"), "block error location");
    }

    private static void fatal(LuaScript sc, String text, int line) {
        check(sc.status() == LuaScript.Status.ERROR && sc.errorKind() == LuaScript.ErrorKind.MAIN && sc.lua == null && sc.lastError().contains(text)
            && sc.errorLine() == line - 1 && sc.lastError().contains("stack traceback:"),
            "main " + sc.name + " " + sc.status() + ": " + sc.lastError());
    }

    private static void repeats(ScriptFixture env) throws Exception {
        ScriptManager.clear();
        long before = LuaLog.sequence();
        String source = """
            log.error("intentional")
            log.error("intentional")
            Services.RunService.Heartbeat:Connect(function() error("each tick") end)
            Services.RunService.Heartbeat:Connect(function() error("another") end)
            """;
        var first = env.execute("repeat.lua", source);
        first.tick();
        var rows = LuaLog.since(before);
        long after = LuaLog.sequence();
        check(rows.stream().filter(r -> r.text().contains("stack traceback:")).count() == 2, "lost first stack");
        check(rows.stream().filter(r -> r.text().contains("intentional")).count() == 2, "combined explicit log.error");
        long[] times = new long[249];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            first.tick();
            times[i] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        System.out.printf(java.util.Locale.ROOT, "Repeated errors passed: two failing callbacks per tick, median %.3f ms, p95 %.3f ms%n",
            times[124] / 1e6, times[236] / 1e6);
        check(first.errorCount() == 250 && first.isRunning() && LuaLog.since(after).isEmpty(), "callback flood: " + first.errorCount());
        check(LuaLog.since(before).stream().filter(r -> r.text().startsWith("[x250]")).count() == 2, "interleaved counts");
        check(CodeEditor.statusText(first, 1).contains("x250") && ScriptManager.scriptStatus(first.name).get("errorCount").equals(250L), "count not visible");
        var second = env.execute(first.name, source);
        second.tick();
        check(second.errorCount() == 1 && first.errorCount() == 250 && LuaLog.sequence() > after, "merged executions");
        var failed = env.execute(first.name, "error('new failure')");
        failed.tick();
        var row = ScriptManager.scriptStatus(first.name);
        check(Boolean.TRUE.equals(row.get("running")) && row.get("executions").equals(2L)
            && row.get("lastStatus").equals("error") && row.get("errorKind").equals("main")
            && CodeEditor.statusText(failed, 2).equals("Script failed (2 still running)"), "mixed file status");
        check(LuaLog.snapshot().stream().noneMatch(r -> r.text().contains("Cleanup failed")), "cleanup before log clear");
        LuaLog.clear();
        second.tick();
        check(second.errorCount() == 1 && LuaLog.snapshot().stream().anyMatch(r -> r.text().contains("stack traceback:")), "lost stack after log clear");
        var longer = env.execute("long.lua", "Services.RunService.Heartbeat:Connect(function() error(string.rep('a', 2100)..'end') end)");
        longer.tick();
        longer.tick();
        check(longer.errorCount() == 2 && LuaLog.snapshot().stream().anyMatch(r -> r.source().equals("long.lua") && r.text().endsWith("end")),
            "long first error was truncated");
    }

    private static void console() {
        var console = ScriptManager.console();
        console.eval("answer=41; error('eval failure')");
        check(console.isRunning() && console.lastError().contains("eval failure"), "console runtime");
        console.eval("if");
        check(console.isRunning() && console.lastError() != null, "console syntax");
        console.eval("assert(answer + 1 == 42)");
        check(console.isRunning() && console.lastError() == null, "F9 did not recover");
        console.eval("Services.RunService.Heartbeat:Connect(function() error('console tick') end)");
        for (int i = 0; i < 50; i++) console.tick();
        check(console.errorCount() == 50 && console.lastError().contains("console tick"), "F9 callback flood");
        long before = LuaLog.sequence();
        console.eval("error('explicit')");
        console.eval("error('explicit')");
        check(LuaLog.since(before).stream().filter(e -> e.text().contains("explicit")).count() == 2, "merged separate F9 commands");
    }
}
