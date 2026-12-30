package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.Objective;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;

final class LevelChecks {
    static void run(Path file) throws Exception {
        var mc = Minecraft.getInstance();
        Files.writeString(file, "");
        var sc = new LuaScript("level.lua", file, false);
        check(sc.start(), "Lua start");
        var first = new Entity();
        first.setId(41);
        mc.level.addEntity(first);
        DrawingTarget link = DrawingTarget.capture(41);
        check(link.resolve(mc.level) == first, "capture drawing");
        WorldEdits.highlight(sc, WorldEdits.ENTITY_HIGHLIGHTS, 41, 12);
        Hitboxes.VISIBLE.put(41, 11);
        WorldEdits.GHOST_ENTITIES.put(first, sc);
        var entityEvent = WorldEvents.class.getDeclaredMethod("entity", ClientLevel.class, Entity.class, boolean.class);
        entityEvent.setAccessible(true);
        entityEvent.invoke(null, new ClientLevel(), first, false);
        check(WorldEdits.GHOST_ENTITIES.containsKey(first), "foreign unload");
        entityEvent.invoke(null, mc.level, first, false);
        check(!WorldEdits.GHOST_ENTITIES.containsKey(first), "unloaded ghost retained");
        check(!WorldEdits.ENTITY_HIGHLIGHTS.containsKey(41) && !Hitboxes.VISIBLE.containsKey(41), "recycled visual state");
        var other = new Entity();
        other.setId(41);
        mc.level.addEntity(other);
        check(link.resolve(mc.level) == null, "recycled numeric ID");
        var holding = Items.class.getDeclaredField("holding");
        holding.setAccessible(true);
        var events = LuaScript.class.getDeclaredField("events");
        events.setAccessible(true);
        var queue = (ArrayDeque<?>) events.get(sc);
        LayoutChecks.checkDropdown(sc, queue);
        checkWorkerLog(mc, events);
        checkDiscord(file);
        checkInventory(mc, sc);
        var local = HudApi.class.getDeclaredField("localSidebar");
        local.setAccessible(true);
        var objective = new Objective(mc.level.getScoreboard());
        local.set(null, objective);
        HudApi.levelChanged(mc.level);
        check(local.get(null) == objective, "same scoreboard");
        holding.setBoolean(null, true);
        Controls.startTrack(sc, 41, 1, false);
        ParticleEvents.listen(sc, true);
        var flame = Identifier.withDefaultNamespace("flame");
        ParticleEvents.enqueue(flame, 1, 2, 3, 0, 0, 0);
        mc.level = new ClientLevel();
        ScriptManager.levelChanged(mc.level);
        check(local.get(null) == null, "stale scoreboard");
        check(!Items.holding() && !Controls.tracking(), "stale item use or tracking");
        ParticleEvents.tick();
        check(queue.isEmpty() && ParticleEvents.active(), "stale particle batch");
        ParticleEvents.enqueue(flame, 4, 5, 6, 0, 0, 0);
        ParticleEvents.tick();
        check(queue.size() == 1, "new level subscription lost");
        other.uuid = first.uuid;
        other.setId(57);
        mc.level.addEntity(other);
        check(link.resolve(mc.level) == other, "UUID after dimension switch");
        DrawingTarget.disconnect();
        check(link.resolve(mc.level) == null, "previous server drawing");
        var compiled = new JavaExec.Compiled(LevelChecks.class.getDeclaredMethod("run", Path.class), 7);
        var code = JavaExec.code(sc);
        code.cache.put("test", compiled);
        int handle = code.retain(compiled);
        var second = new LuaScript("level.lua", file, false);
        check(second.start(), "second execution");
        check(!JavaExec.code(second).handles.containsKey(handle) && second.javaCode.cache.isEmpty(), "shared Java class");
        sc.finish();
        check(sc.javaCode == null && !ParticleEvents.active(), "finish retained class or subscriber");
        second.kill(null);
        check(second.javaCode == null, "Clear retained Java code");
        System.out.println("Level checks passed: ghosts, scoreboard, dropdown, deferred logs, RPC, ID reuse, disconnect, item, camera, particles and Java handles");
    }

    private static void checkDiscord(Path file) throws Exception {
        // Ordinary read-only test files stand in for the two independent pipe handles.
        var pipe = DiscordRpc.class.getDeclaredField("pipe");
        var user = DiscordRpc.class.getDeclaredField("user");
        pipe.setAccessible(true);
        user.setAccessible(true);
        try (var stale = new java.io.RandomAccessFile(file.toFile(), "r");
             var active = new java.io.RandomAccessFile(file.toFile(), "r")) {
            pipe.set(null, active);
            var ready = com.google.gson.JsonParser.parseString("""
                {"evt":"READY","data":{"user":{"username":"current"}}}
                """).getAsJsonObject();
            check(DiscordRpc.receive(active, 1, ready), "current RPC");
            check(!DiscordRpc.receive(stale, 2, ready), "stale RPC close");
            DiscordRpc.disconnected(stale);
            check(pipe.get(null) == active && user.get(null).equals("current"), "old reader disconnected new pipe");
            DiscordRpc.close();
            check(!DiscordRpc.receive(active, 1, ready) && user.get(null).equals(""), "RPC data after Clear");
        } finally { DiscordRpc.close(); }
    }

    private static void checkInventory(Minecraft mc, LuaScript sc) {
        var inv = mc.player.getInventory();
        inv.setItem(0, new ItemStack(1));
        Ghost.showItem(sc, mc.player, 0, new ItemStack(2));
        Ghost.showItem(sc, mc.player, 0, new ItemStack(3));
        ServicesApi.clearGhosts();
        check(inv.getItem(0).value() == 1, "original item");
        Ghost.showItem(sc, mc.player, 0, new ItemStack(4));
        inv.setItem(0, new ItemStack(5));
        ServicesApi.clearGhosts();
        check(inv.getItem(0).value() == 5, "server item overwritten");
        Ghost.showItem(sc, mc.player, 0, ItemStack.EMPTY);
        mc.player = new net.minecraft.client.player.LocalPlayer();
        ServicesApi.clearGhosts();
        check(mc.player.getInventory().getItem(0) == ItemStack.EMPTY, "respawn restored previous inventory");
    }

    private static void checkWorkerLog(Minecraft mc, java.lang.reflect.Field events) throws Exception {
        var console = ScriptManager.console();
        check(console.start(), "console for worker log");
        var queue = (ArrayDeque<?>) events.get(console);
        queue.clear();
        Thread.ofPlatform().start(() -> LuaLog.info("worker", "translator ready")).join();
        check(queue.isEmpty() && mc.tasks.size() == 1, "worker accessed Lua directly");
        mc.tasks.remove().run();
        check(queue.size() == 1 && ((Object[]) queue.remove())[0].equals("consolelog"), "missing deferred log");
        Thread.ofPlatform().start(() -> LuaLog.info("worker", "old log")).join();
        ScriptManager.clear();
        check(console.start(), "console restart");
        queue.clear();
        mc.tasks.remove().run();
        check(queue.isEmpty(), "worker log survived Clear");
        console.kill(null);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
