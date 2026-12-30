package dev.luancher.mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

/** Client callbacks without a window or a running game loop. */
final class FrameChecks {
    static void run(Path file) throws Exception {
        Files.writeString(file, """
            local frames = 0
            on("renderframe", function(dt)
              frames = frames + 1
              assert(math.abs(dt - frames / 100) < 1e-8)
              if frames == 2 then assert(test.renderFrames(false)) end
              total = frames
            end)
            on("resourcesreloaded", function(generation) loaded = generation end)
            assert(test.renderFrames(true))
            assert(test.resourceReloads(true))
            """);
        var sc = new LuaScript("frame.lua", file, false);
        check(sc.start(), "frame start");
        var l = sc.lua;
        LuaApi.pushNatives(sc, l);
        l.setGlobal("test");
        sc.tick();
        labels(sc);
        var events = LuaScript.class.getDeclaredField("events");
        events.setAccessible(true);
        var queue = (ArrayDeque<?>) events.get(sc);
        ClientViewApi.rendered(10_000_000);
        ClientViewApi.rendered(20_000_000);
        ClientViewApi.rendered(30_000_000);
        check(queue.isEmpty() && sc.lastError() == null, "frame queue: " + sc.lastError());
        l.run("assert(total == 2 and loaded == nil)");
        ClientViewApi.resourcesReloaded();
        check(queue.size() == 1, "resource reload");
        sc.tick();
        l.run("assert(loaded == 1 and total == 2)");
        l.run("assert(test.renderFrames(true))");
        Path obj = Files.createTempFile(Path.of("."), "frame-", ".obj");
        ModelApi.Asset model;
        try {
            Files.writeString(obj, "v 0 0 0\nv 0 1 0\nv 1 0 0\nf 1 2 3\n");
            model = new ModelApi.Asset(sc, ModelMesh.load(obj.toAbsolutePath().normalize().getParent(), obj.getFileName().toString()));
        } finally { Files.deleteIfExists(obj); }
        map("MODELS").put(9, model);
        try {
            l.run("""
                local ok, progress = test.modelAnimationProgress(9)
                assert(ok and progress == nil)
                assert(not test.modelAnimationListen(9, 0))
                assert(test.modelAnimationListen(9, true))
                """);
            var clip = new ModelRig.Clip("Hat", 2, List.of());
            var player = model.player;
            player.play(clip, false, 1, 0);
            check(player.progress(500_000_000).get("Progress").equals(0.25), "progress");
            player.speed(0, 500_000_000);
            ModelApi.tick(3_000_000_000L);
            check(queue.isEmpty() && player.progress(3_000_000_000L).get("Playing").equals(false), "pause");
            player.speed(2, 3_000_000_000L);
            ModelApi.tick(3_749_999_999L);
            check(queue.isEmpty(), "premature end");
            ModelApi.tick(3_750_000_000L);
            ModelApi.tick(4_000_000_000L);
            var end = (Object[]) queue.removeFirst();
            check(queue.isEmpty() && end[0].equals("modelanimationend") && end[1].equals(9) && end[2].equals("Hat"), "exactly once");
            l.run("local ok,p = test.modelAnimationProgress(9) assert(ok and p.Finished and p.Time == 2 and p.Progress == 1)");
            player.play(clip, true, 1, 0);
            ModelApi.tick(5_000_000_000L);
            check(queue.isEmpty() && player.time(5_000_000_000L) == 1, "loop");
            player.play(clip, false, 1, 0);
            player.stop();
            ModelApi.tick(5_000_000_000L);
            check(queue.isEmpty(), "stop");
            player.play(new ModelRig.Clip("Zero", 0, List.of()), false, 1, 0);
            ModelApi.tick(0);
            check(queue.size() == 1 && player.progress(0).get("Progress").equals(1d), "zero duration");
            queue.clear();
            l.run("assert(test.modelAnimationListen(9, false))");
            check(map("END_LISTENERS").isEmpty(), "disconnect");
            l.run("assert(test.modelAnimationListen(9, true))");
        } finally { sc.kill(null); }
        check(map("END_LISTENERS").isEmpty() && model.unloaded, "asset release");
        for (String field : List.of("RELOADS", "FRAMES")) {
            var f = ClientViewApi.class.getDeclaredField(field);
            f.setAccessible(true);
            check(((java.util.Set<?>) f.get(null)).isEmpty(), "leaked " + field);
        }
        check(queue.isEmpty(), "pending event after Clear");
        System.out.println("Frame checks passed: immediate delivery, subscription cleanup, reload and off-screen animation clock");
    }

    private static void labels(LuaScript sc) throws Exception {
        var config = ClientConfig.class.getDeclaredField("instance");
        config.setAccessible(true);
        var original = config.get(null);
        config.set(null, new ClientConfig());
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            mc.window = new com.mojang.blaze3d.platform.Window();
            var view = new Billboards.Projection(mc.gameRenderer.mainCamera(), UiApi.viewport());
            for (int z : new int[]{-100, -1, 0, 1}) for (int i = -10; i <= 10; i++) {
                double[] expected = CameraMods.worldToScreen(i, -i, z);
                check(view.project(i, -i, z) == (expected != null), "visibility");
                if (expected != null) check(view.x == expected[0] && view.y == expected[1], "projected point");
            }
            var tag = new Billboards.Tag(-1, sc);
            String first = tag.withDistance("A", 3);
            check(first == tag.withDistance("A", 3.2), "reuse distance");
            check(!first.equals(tag.withDistance("A", 3.6)) && !first.equals(tag.withDistance("B", 3)), "stale caption");
            var out = new net.minecraft.client.gui.GuiGraphicsExtractor();
            sc.lua.run("local ok,id=test.bbNew() assert(ok) labelId=id assert(test.bbSet(id,'Point',0,0,-5)) "
                + "assert(test.bbSet(id,'Text','Here')) assert(test.bbSet(id,'BackgroundTransparency',1))");
            Billboards.draw(out, mc, 0, net.minecraft.world.phys.Vec3.ZERO);
            check(out.labels == 1, "fixed label");
            sc.lua.run("assert(test.bbSet(labelId,'Offset',300))");
            Billboards.draw(out, mc, 0, net.minecraft.world.phys.Vec3.ZERO);
            check(out.labels == 1, "stale offset");
            sc.lua.run("assert(test.bbSet(labelId,'Offset',0)) assert(test.bbSet(labelId,'Block',0,0,10))");
            Billboards.draw(out, mc, 0, net.minecraft.world.phys.Vec3.ZERO);
            check(out.labels == 1, "point behind camera");
        } finally {
            Billboards.releaseOwnedBy(sc);
            config.set(null, original);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, ModelApi.Asset> map(String name) throws Exception {
        var field = ModelApi.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<Integer, ModelApi.Asset>) field.get(null);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
