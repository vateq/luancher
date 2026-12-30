package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.luancher.mod.ExecutionChecks.check;

/** Test the actual storage paths inside an isolated game root. Never start Fabric, a client, or a socket. */
final class StartupScenarioChecks {
    static void run() throws Exception {
        try (var fixture = new ScriptFixture()) {
            Path scripts = ScriptManager.scriptsDir();
            Files.delete(scripts); // empty test directory
            ScriptManager.prepareScripts();
            for (var dir : ScriptManager.SYSTEM_FOLDERS) check(Files.isDirectory(scripts.resolve(dir)), "missing " + dir);
            fixture.write("autorun/first.lua", "error('stale autorun')");
            ScriptManager.refresh();
            check(ScriptManager.files().contains("autorun/first.lua"), "test setup");
            Files.move(scripts, scripts.resolveSibling("original"));
            Files.writeString(scripts, "not a directory");
            ScriptManager.prepareScripts();
            check(ScriptManager.files().isEmpty(), "unreadable directory retained autorun");
            LuancherMod.endTick(Minecraft.getInstance());
            check(!ClientFeature.SCRIPT_TICK.disabled(), "tick failed without script folder");
            Files.delete(scripts);
            ScriptManager.prepareScripts();
            check(!Files.exists(Bridge.file()) && !Files.exists(Bridge.ownFile()), "unexpected bridge file");
            settings(scripts.resolveSibling("config").resolve("luancher-client.json"));
            guards();
        }
        System.out.println("Startup scenarios passed: missing and blocked directory, offline menu, locked and broken settings, migration, concurrent saves");
    }

    private static void settings(Path path) throws Exception {
        check(ClientConfig.load(path).showLogo, "missing settings");
        for (String invalid : new String[]{"{", "null", "[]", "x".repeat(65537)}) {
            Files.writeString(path, invalid);
            var cfg = ClientConfig.load(path);
            check(cfg.editorScale == 1 && cfg.uiSize == 2 && Files.readString(path).equals(invalid), "damaged settings rewritten");
        }
        Files.writeString(path, "{\"guiScale\":3,\"editorScale\":\"NaN\",\"accent\":null,\"showLogo\":false,\"editorTabSize\":99}");
        var a = ClientConfig.load(path);
        check(a.uiSize == 3 && a.guiScale == 3 && a.editorScale == 1 && a.editorTabSize == 8
            && a.accent.equals("#3DDC84") && !a.showLogo, "0.6 settings");
        if (System.getProperty("os.name").startsWith("Windows")) {
            try (var lock = Files.newByteChannel(path, StandardOpenOption.READ, com.sun.nio.file.ExtendedOpenOption.NOSHARE_READ)) {
                check(ClientConfig.load(path).showLogo, "locked config fallback");
            }
        }
        var b = new ClientConfig();
        b.uiSize = 1.5;
        var ready = new CyclicBarrier(2);
        var other = new FutureTask<Void>(() -> {
            for (int i = 0; i < 12; i++) {
                ready.await(3, TimeUnit.SECONDS);
                b.saveTo(path);
            }
            return null;
        });
        Thread.ofPlatform().daemon().start(other);
        for (int i = 0; i < 12; i++) {
            ready.await(3, TimeUnit.SECONDS);
            a.saveTo(path);
        }
        other.get(5, TimeUnit.SECONDS);
        var result = ClientConfig.load(path);
        check(result.showLogo ? result.uiSize == 1.5 : result.uiSize == 3, "partial config");
        try (var files = Files.list(path.getParent())) {
            check(files.noneMatch(f -> f.toString().endsWith(".tmp")), "temporary file leaked");
        }
    }

    private static void guards() throws Exception {
        var count = new AtomicInteger();
        long seq = LuaLog.sequence();
        Runnable task = () -> ClientFeature.FRAME.run(() -> {
            count.incrementAndGet();
            throw new IllegalStateException("guard test");
        });
        var worker = Thread.ofPlatform().daemon().start(task);
        worker.join();
        for (int i = 0; i < 200; i++) task.run();
        check(count.get() == 1 && LuaLog.since(seq).stream().filter(e -> e.text().contains("guard test")).count() == 1
            && LuaLog.since(seq).stream().anyMatch(e -> e.text().contains("StartupScenarioChecks.")), "missing or repeated stack");
        check(ClientFeature.UI_INPUT.allow(() -> { throw new NoSuchMethodError("listener"); }), "event swallowed");
        check(!ClientFeature.UI_INPUT.handled(() -> true), "disabled control consumed the event");
        ClientFeature.EFFECTS.run(count::incrementAndGet);
        check(count.get() == 2, "stopped unrelated callback");
        var root = new UiApi.El(1, null, "ScrollingFrame");
        root.clips = true;
        root.w = 180;
        root.h = 100;
        var child = new UiApi.El(2, null, "TextButton");
        child.text = "draw";
        child.parent = root;
        root.children.add(child);
        var g = new GuiGraphicsExtractor() {
            @Override public void text(Font font, String text, int x, int y, int color, boolean shadow) {
                throw new IllegalStateException("text test");
            }
        };
        var mc = Minecraft.getInstance();
        var previous = mc.window;
        var config = ClientConfig.get();
        boolean smooth = config.smoothFont;
        try {
            config.smoothFont = false;
            mc.window = new com.mojang.blaze3d.platform.Window();
            g.pose().pushMatrix().translate(42, 16);
            ClientFeature.UI.run(() -> UiApi.drawChildren(g, mc.font, root, false));
            check(ClientFeature.UI.disabled() && g.clips == 0 && g.pose().m20() == 42, "drawing state after failure");
            g.pose().popMatrix();
            check(g.pose().m20() == 0, "matrix leaked");
        } finally {
            mc.window = previous;
            config.smoothFont = smooth;
            UiInputChecks.<java.util.List<?>>get("DRAWN").clear();
        }
        ScriptManager.clear();
        ClientFeature.FRAME.run(count::incrementAndGet);
        check(count.get() == 3 && !ClientFeature.UI_INPUT.disabled() && !ClientFeature.UI.disabled(), "Clear failed to re-enable");
        System.out.println("Feature guards passed: once, thread isolation, fallback, scissor, pose and Clear");
    }
}
