package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

final class SelfTestChecks {
    private static List<String> reports() throws Exception {
        var reports = new ArrayList<String>();
        try (var files = Files.list(ScriptManager.workspaceDir())) {
            for (var file : files.toList()) {
                if (!file.getFileName().toString().matches("selftest-[0-9a-f-]+[.]txt")) throw new AssertionError(file);
                reports.add(Files.readString(file));
            }
        }
        return reports;
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void run() throws Exception {
        var mc = Minecraft.getInstance();
        var previous = mc.window;
        var smooth = ClientConfig.get().smoothFont;
        try (var env = new ScriptFixture()) {
            ClientConfig.get().smoothFont = false;
            ScriptManager.prepareScripts();
            mc.player = new LocalPlayer();
            mc.level = new ClientLevel();
            mc.window = new com.mojang.blaze3d.platform.Window();
            SelfTest.request(mc);
            SelfTest.tick(mc);
            SelfTest.cancel();
            mc.server = new IntegratedServer();
            mc.localServer = false;
            SelfTest.request(mc);
            SelfTest.tick(mc);
            SelfTest.cancel();
            mc.localServer = true;
            mc.server.published = true;
            SelfTest.request(mc);
            SelfTest.tick(mc);
            SelfTest.cancel();
            mc.server.published = false;
            for (int i = 0; i < 50; i++) SelfTest.tick(mc);
            require(reports().isEmpty(), "Unexpected automatic, multiplayer or LAN test");
            var user = env.execute("user.lua", "while true do wait() end");
            SelfTest.request(mc);
            SelfTest.request(mc);
            for (int i = 0; i < SelfTest.TICKS; i++) {
                SelfTest.tick(mc);
                ClientViewApi.rendered(50_000_000);
            }
            var output = reports();
            require(output.size() == 1 && user.isRunning(), "Expected an isolated run");
            var report = output.getFirst();
            // A standalone fixture has neither transformed Minecraft nor populated registries.
            // A report which pretends those checks passed would be a false positive.
            require(report.contains("FAIL  game interfaces") && report.contains("FAIL  player position"), report);
            require(report.contains("COMPLETE") && report.contains("40 ticks") && report.contains(" ms"), report);
            require(mc.getSoundManager().listener == null && !ParticleEvents.active(), "diagnostics left active listeners");
            for (String check : List.of("Lua sandbox", "hidden UI", "protected call", "model parser", "model API",
                    "HUD title", "Lua viewport", "event subscriptions", "vector and color",
                    "camera", "inventory and hotbar", "screen metrics", "frame delivery", "profiler and queue", "isolated cleanup")) {
                require(report.contains("PASS  " + check), report);
            }
            SelfTest.request(mc);
            SelfTest.tick(mc);
            ScriptManager.clear();
            SelfTest.request(mc);
            SelfTest.tick(mc);
            mc.server.published = true;
            SelfTest.tick(mc);
            require(reports().stream().filter(s -> s.contains("CANCELLED") && s.contains("PASS  isolated cleanup")).count() == 2,
                "Clear and opening to LAN should stop a running probe");
            System.out.println("SelfTest checks passed: manual, private, timed, isolated, local report, cancellation");
        } finally {
            mc.localServer = true;
            mc.server = null;
            mc.window = previous;
            mc.level = null;
            mc.player = null;
            ClientConfig.get().smoothFont = smooth;
        }
    }
}
