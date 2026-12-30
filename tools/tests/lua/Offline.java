import dev.luancher.mod.PyTranspiler;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;

/** One interpreter per test, like a new Execute. Only the script interpreter and transpiler are used. */
class Offline {
    static final Path TESTS = Path.of("tools/tests/lua");
    static final Path TEMP = Path.of("lua-mod/build/tmp/lua-offline");
    static int passed, failed;

    static void run(String test, String variant, String code) throws Exception {
        String name = test + " " + variant;
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            lua.push(variant);
            lua.setGlobal("VARIANT");
            lua.push(code);
            lua.setGlobal("TEST_CODE");
            String widgets = test.equals("library") || test.startsWith("ui") ? Files.readString(TESTS.resolve("widgets.lua")) : "";
            lua.run(Files.readString(TESTS.resolve("mock.lua")) + "\n" + widgets + "\n"
                + Files.readString(TESTS.resolve(test + ".lua")) + "\nfinish()");
            System.out.println("PASS " + name);
            passed++;
        } catch (RuntimeException e) {
            System.err.println("FAIL " + name + "\n" + e);
            failed++;
        }
    }

    // Each Execute gets a new VM. Clear ends even an infinite loop by closing the VM.
    // The host ledgers in mock.lua/widgets.lua belong to the same test execution, never to the real client.
    static void lifecycle(String name, String code) throws Exception {
        String source = Files.readString(TESTS.resolve("mock.lua")) + "\n"
            + Files.readString(TESTS.resolve("widgets.lua")) + "\n"
            + Files.readString(TESTS.resolve("lifecycle.lua")) + "\nfinish()";
        String first = null;
        for (String phase : new String[]{"world", "restart", "menu"}) {
            try (Lua51 lua = new Lua51()) {
                lua.openLibraries();
                lua.push(phase);
                lua.setGlobal("VARIANT");
                lua.push(code);
                lua.setGlobal("TEST_CODE");
                lua.push(name);
                lua.setGlobal("TEST_NAME");
                lua.run(source);
                if (!phase.equals("menu")) {
                    lua.getGlobal("RESOURCE_STATE");
                    String state = lua.toString(-1);
                    if (state == null || (first != null && !state.equals(first))) {
                        throw new IllegalStateException("UI/binds/capture/busy/subscriptions changed: " + first + " -> " + state);
                    }
                    first = state;
                }
            } catch (RuntimeException e) {
                System.err.println("FAIL " + name + " " + phase + "\n" + e);
                failed++;
                return;
            }
        }
        passed++;
    }

    static void allResources() throws Exception {
        int count = 0, before = passed;
        for (String group : new String[]{"scripts", "imports"}) {
            try (var files = Files.list(Path.of("launcher-app/resources", group))) {
                for (Path path : files.sorted().toList()) {
                    String file = path.getFileName().toString();
                    if (!file.endsWith(".lua")) continue;
                    count++;
                    String code = group.equals("scripts") ? Files.readString(path) :
                        Files.readString(TEMP.resolve(file.substring(0, file.length() - 4) + ".example.lua"));
                    lifecycle(group + "/" + file, code);
                }
            }
        }
        System.out.printf("Resource cycles: %d/%d (Execute, close, Execute, close, menu)%n", passed - before, count);
    }

    // The editor parser does not enforce Lua 5.1's 200-local limit. Use the actual compiler as well.
    static void compileExamples() throws Exception {
        int count = 0;
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            for (String file : Files.readAllLines(TEMP.resolve("cases.txt"))) {
                try {
                    String source = Files.readString(TEMP.resolve(file));
                    if (file.endsWith(".mpy")) {
                        source = PyTranspiler.toLua(source);
                        Files.writeString(TEMP.resolve(file + ".lua"), source);
                    }
                    lua.push(source);
                    lua.setGlobal("SOURCE");
                    lua.run("assert(loadstring(SOURCE))");
                    count++;
                } catch (RuntimeException e) {
                    System.err.println("FAIL compile " + file + "\n" + e);
                    failed++;
                }
            }
        }
        System.out.println("Compiled " + count + " translated examples");
    }

    // Wall time per tick across the selected states, including the JNI call and a busy check.
    static void benchmark(String variant) throws Exception {
        boolean observed = variant.startsWith("observe-");
        Lua51[] states = new Lua51[observed ? 1 : 10];
        String code = Files.readString(TESTS.resolve("mock.lua")) + "\n" + Files.readString(TESTS.resolve(observed ? "observe_benchmark.lua" : "benchmark.lua"));
        try {
            for (int i = 0; i < states.length; i++) {
                var lua = states[i] = new Lua51();
                lua.openLibraries();
                lua.push(variant.replace("observe-", ""));
                lua.setGlobal("VARIANT");
                lua.run(code);
            }
            int ticks = 300;
            double[] samples = new double[11];
            for (int batch = -2; batch < samples.length; batch++) {
                long start = System.nanoTime();
                for (int tick = 0; tick < ticks; tick++) {
                    for (Lua51 lua : states) {
                        lua.getGlobal("bench");
                        lua.pCall(0, 0);
                    }
                }
                if (batch >= 0) samples[batch] = (System.nanoTime() - start) / (1000.0 * ticks);
            }
            java.util.Arrays.sort(samples);
            String counters = "";
            if (observed) {
                var lua = states[0];
                lua.getGlobal("counts");
                lua.pCall(0, 1);
                counters = ", " + lua.toString(-1);
            }
            System.out.printf(java.util.Locale.ROOT, "%d VM %s, us/tick: median %.2f, p90 %.2f%s%n",
                states.length, variant, samples[5], samples[9], counters);
        } finally {
            for (Lua51 lua : states) if (lua != null) lua.close();
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].endsWith(".test.lua")) {
            for (String file : args) run(file.substring(0, file.length() - 4), "", "");
            if (failed > 0) throw new AssertionError("See the failing case above");
            return;
        }
        for (String kind : new String[]{"shared", "same", "active", "slots"})
            for (int count : new int[]{10, 50}) benchmark("observe-" + kind + count);
        if (args.length == 1 && args[0].equals("observe")) return;
        compileExamples();
        allResources();
        benchmark("idle");
        benchmark("heartbeat");
        try (var files = Files.list(TESTS)) {
            for (String file : files.map(p -> p.getFileName().toString()).sorted().toList()) {
                if (file.endsWith(".test.lua")) run(file.substring(0, file.length() - 4), "", "");
            }
        }
        for (String id : Files.readAllLines(TEMP.resolve("libraries.txt"))) {
            run("library", id, Files.readString(TEMP.resolve(id + ".example.lua")));
        }
        for (String id : new String[]{"model_outfit", "world_panel"}) {
            String name = id + ".lua";
            run("ui_" + id, "original", Files.readString(Path.of("launcher-app/resources/scripts", name)));
            run("ui_" + id, "blocks", Files.readString(TEMP.resolve(name + ".blocks.lua")));
            run("ui_" + id, "back", Files.readString(TEMP.resolve(name + ".back.lua")));
            run("ui_" + id, "mpy", Files.readString(TEMP.resolve(name + ".mpy.lua")));
        }
        run("models", "async", "");
        run("models", "fallback", "");
        String original = Files.readString(Path.of("launcher-app/resources/scripts/model_hat.lua"));
        for (String variant : new String[]{"normal", "empty", "root", "restore", "menu", "menuCancel", "missing", "cancel", "fallback"}) {
            run("hat", variant, original);
        }
        run("hat", "blocks", Files.readString(TEMP.resolve("model_hat.lua.blocks.lua")));
        run("hat", "back", Files.readString(TEMP.resolve("model_hat.lua.back.lua")));
        run("hat", "mpy", Files.readString(TEMP.resolve("model_hat.lua.mpy.lua")));
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) throw new AssertionError("See the failing case above");
    }
}
