package dev.luancher.mod;

import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import party.iroiro.luajava.JFunction;

import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static dev.luancher.mod.ExecutionChecks.check;
import static dev.luancher.mod.ResourceChecks.map;

/** Real scheduler and bridge methods. No network, window, GPU or audio device. */
final class ClearChecks {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final String SETUP = """
        Services.InstanceService.Create("TextLabel")
        Services.HookService.HookPacket("punch", function() end)
        Services.SoundService.OnSound:Connect(function() end)
        """;

    static void run() throws Exception {
        try (var env = new ScriptFixture()) {
            mc.level = new ClientLevel();
            mc.player = new LocalPlayer();
            ScriptManager.levelChanged(mc.level);
            one(env);
            firstTick(env);
            backgroundDelivery(env);
            callback(env);
            hook(env);
            debugger(env);
            loading(env);
            var dir = Files.createDirectories(ScriptManager.workspaceDir());
            Files.writeString(dir.resolve("tiny.obj"), "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
            bulk(env); // warm up
            long[] times = new long[7];
            for (int i = 0; i < times.length; i++) times[i] = bulk(env);
            Arrays.sort(times);
            System.out.printf(Locale.ROOT, "Clear passed: callback, debugger, loading and 20 executions, 1000 blocks, 200 entities, 32 models. Median %.3f ms, max %.3f ms (%d runs)%n",
                times[3] / 1e6, times[6] / 1e6, times.length);
            lifetime(env);
        } finally {
            mc.level = null;
            mc.player = null;
            ScriptManager.levelChanged(null);
        }
    }

    /** Clear stops the shown script. Others keep running with their UI, and End (clear) stops the rest. */
    private static void one(ScriptFixture env) throws Exception {
        var first = env.execute("first.lua", SETUP);
        var again = ScriptManager.execute("first.lua");
        var other = env.execute("other.lua", SETUP);
        var console = ScriptManager.console();
        console.eval("x = 1");
        for (var sc : java.util.List.of(first, again, other)) sc.tick();
        check(UiApi.owns(first) && PacketHookApi.owns(again), "setup did not run");
        check(ScriptManager.clear("first.lua") == 2 && ScriptManager.clear("first.lua") == 0, "wrong run count");
        check(!first.isRunning() && !again.isRunning() && !UiApi.owns(first) && !PacketHookApi.owns(again), "shown script still active");
        check(other.isRunning() && UiApi.owns(other) && PacketHookApi.owns(other) && console.isRunning(), "Clear touched another script: "
            + other.status() + " " + UiApi.owns(other) + " " + PacketHookApi.owns(other) + " " + console.status() + " " + other.lastError());
        check(ScriptManager.clear("console") == 1 && !console.isRunning() && other.isRunning(), "console Clear");
        ScriptManager.clear();
        closed(other);
    }

    private static void firstTick(ScriptFixture env) throws Exception {
        ScriptManager.prepareScripts();
        env.write("autorun/first.lua", SETUP + "waitTicks(1)\nerror('startup interrupted')");
        env.write("autorun/second.lua", "hookfunction(Enum.Packet.Attack, function(p) p:Cancel() end)");
        env.write("manual.lua", "error('not autorun')");
        ScriptManager.refresh();
        var done = ScriptManager.class.getDeclaredField("autorunDone");
        done.setAccessible(true);
        done.setBoolean(null, false);
        ScriptManager.autorun();
        var first = ScriptManager.last("autorun/first.lua");
        var other = ScriptManager.last("autorun/second.lua");
        first.tick();
        other.tick();
        check(PacketHookApi.owns(first) && UiApi.owns(first) && PacketHookApi.owns(other), "autorun setup");
        Object connection = new Object();
        var packet = new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(0);
        long id = PacketSpy.keep(packet, true, first, 0, 0);
        PacketSpy.hold(first, id, Map.of(), connection);
        first.tick();
        check(first.status() == LuaScript.Status.ERROR && first.lua == null && !PacketHookApi.owns(first)
            && !UiApi.owns(first) && !PacketSpy.sendHeld(first, id, connection, p -> { throw new AssertionError("late send"); }),
            "startup error retained owned resources");
        ScriptManager.autorun();
        check(ScriptManager.last("manual.lua") == null && ScriptManager.runningCount() == 1
            && PacketHookApi.owns(other) && ScriptManager.last(first.name) == first, "repeated or interrupted autorun");
        ScriptManager.clear();
        ScriptManager.autorun();
        check(ScriptManager.runningCount() == 0 && !PacketHookApi.owns(other), "End restarted autorun");
    }

    private static void backgroundDelivery(ScriptFixture env) throws Exception {
        String listener = "seen = 0; on('late', function() seen = seen + 1 end)";
        var original = env.execute("again.lua", listener);
        var other = env.execute("receiver.lua", listener);
        original.tick();
        other.tick();
        ScriptManager.console().eval(listener);
        Thread.ofPlatform().start(() -> ScriptManager.broadcast("late")).join();
        ScriptManager.clear(original.name);
        ScriptManager.clear("console");
        var replacement = ScriptManager.execute(original.name);
        replacement.tick();
        ScriptManager.console().eval(listener);
        while (!mc.tasks.isEmpty()) mc.tasks.remove().run();
        other.tick();
        replacement.tick();
        ScriptManager.console().tick();
        other.lua.run("assert(seen == 1, 'missed event in unchanged execution')");
        replacement.lua.run("assert(seen == 0, 'old worker event reached new execution')");
        ScriptManager.console().lua.run("assert(seen == 0, 'old worker event reached restarted console')");
        ScriptManager.clear();
    }

    private static void callback(ScriptFixture env) throws Exception {
        var sc = env.execute("inside.lua", SETUP + """
            once("test", function()
                clearNow()
                Services.GhostService.SetName("after Clear")
            end)
            """);
        sc.lua.push((JFunction) l -> {
            ScriptManager.clear();
            check(sc.lua != null && sc.isClosing(), "closed a live Lua stack");
            return 0;
        });
        sc.lua.setGlobal("clearNow");
        sc.tick();
        sc.queue("test");
        sc.queue("test");
        sc.tick();
        closed(sc);
        check(Ghost.name == null && sc.lastError() == null && LuaScript.running == 0, "work or error after Clear");
    }

    private static void hook(ScriptFixture env) throws Exception {
        var sc = env.execute("hook.lua", """
            Services.HookService.HookPacket("punch", function() clearNow() return false end)
            """);
        sc.lua.push((JFunction) l -> { ScriptManager.clear(); return 0; });
        sc.lua.setGlobal("clearNow");
        sc.tick();
        Object result = sc.callSync("packet", 1, 23, true, "punch");
        closed(sc);
        check(result == null && sc.lastError() == null, "cleared hook still cancelled packet");
    }

    private static void debugger(ScriptFixture env) throws Exception {
        Debugger.configure("paused.lua", JsonParser.parseString("[4]").getAsJsonArray());
        var sc = env.execute("paused.lua", SETUP + "Services.GhostService.SetName('resumed')");
        var request = new FutureTask<>(() -> {
            try {
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!Boolean.TRUE.equals(Debugger.state().get("paused")) && System.nanoTime() < until)
                    LockSupport.parkNanos(100_000);
                check(Boolean.TRUE.equals(Debugger.state().get("paused")), "missed breakpoint");
                return ScriptFixture.route("POST", "/clear");
            } finally { Debugger.clearAll(); }
        });
        Thread.ofPlatform().daemon().start(request);
        sc.tick();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!request.isDone() && System.nanoTime() < until) {
            var task = mc.tasks.poll();
            if (task != null) task.run();
            else LockSupport.parkNanos(100_000);
        }
        check(Map.of("ok", true).equals(request.get(1, TimeUnit.SECONDS)), "Clear route failed");
        check(Boolean.FALSE.equals(Debugger.state().get("paused")) && Ghost.name == null && sc.debuggerStopped, "debugger resumed code");
        closed(sc);
    }

    private static void loading(ScriptFixture env) throws Exception {
        var sc = env.execute("loading.lua", SETUP + "waitTicks(5)\nServices.GhostService.SetName('late')");
        sc.tick();
        WorldEdits.ghostBlock(sc, BlockPos.ZERO, new BlockState(false));
        WorldEdits.ghostEntity(sc, new Entity());
        mc.level = null;
        mc.player = null;
        ScriptManager.levelChanged(null);
        ScriptManager.clear();
        closed(sc);
        mc.level = new ClientLevel();
        mc.player = new LocalPlayer();
        ScriptManager.levelChanged(mc.level);
        for (int i = 0; i < 10; i++) sc.tick();
        check(Ghost.name == null && WorldEdits.GHOST_ENTITIES.isEmpty() && map(WorldEdits.class, "edits").isEmpty(), "changes carried over");
    }

    private static final class Level extends ClientLevel {
        private final Map<Long, BlockState> blocks = new HashMap<>();
        private final Map<Integer, Entity> entities = new HashMap<>();
        @Override public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos.asLong(), state); }
        @Override public boolean setBlock(BlockPos pos, BlockState next, int flags) {
            if (next == state) blocks.remove(pos.asLong());
            else blocks.put(pos.asLong(), next);
            return true;
        }
        @Override public void addEntity(Entity e) { entities.put(e.getId(), e); }
        @Override public Entity getEntity(int id) { return entities.get(id); }
        @Override public void removeEntity(int id, Entity.RemovalReason reason) { entities.remove(id).removed = true; }
    }

    private static long bulk(ScriptFixture env) throws Exception {
        var level = new Level();
        mc.level = level;
        ScriptManager.levelChanged(level);
        var all = new ArrayList<LuaScript>();
        for (int i = 0; i < 20; i++) {
            var sc = env.execute("bulk.lua", SETUP);
            sc.tick();
            all.add(sc);
            for (int j = 0; j < 50; j++)
                WorldEdits.ghostBlock(sc, new BlockPos(i, 64, j), new BlockState(false));
            for (int j = 0; j < 10; j++) WorldEdits.ghostEntity(sc, new Entity());
            model(sc, i);
            if (i < 12) model(sc, i + 20);
        }
        check(level.blocks.size() == 1000 && level.entities.size() == 200 && ScriptManager.runningCount("bulk.lua") == 20
            && ModelApi.active() && ModelApi.attachments().size() == 32, "bulk setup");
        long start = System.nanoTime();
        ScriptManager.clear();
        long elapsed = System.nanoTime() - start;
        for (var sc : all) closed(sc);
        check(level.blocks.isEmpty() && level.entities.isEmpty() && map(WorldEdits.class, "edits").isEmpty()
            && WorldEdits.GHOST_ENTITIES.isEmpty(), "bulk world restoration");
        return elapsed;
    }

    private static ModelApi.Asset model(LuaScript sc, int id) throws Exception {
        var model = new ModelApi.Asset(sc, ModelMesh.load(ScriptManager.workspaceDir(), "tiny.obj"));
        model.textures.add(new ModelApi.Texture(id, Identifier.withDefaultNamespace("offline/" + id)));
        map(ModelApi.class, "MODELS").put(id, model);
        map(ModelApi.class, "ATTACHED").put(id, new ModelApi.Attachment(model, mc.player.uuid, ModelApi.Part.Head, ModelApi.Options.DEFAULT));
        var active = ModelApi.class.getDeclaredField("active");
        active.setAccessible(true);
        active.setBoolean(null, true);
        return model;
    }

    /** LuaJava tracks both states and Java views of their child coroutines by ID. Count occupied slots. */
    private static long luaSlots() throws Exception {
        var registry = party.iroiro.luajava.AbstractLua.class.getDeclaredField("instances");
        registry.setAccessible(true);
        var table = registry.get(null);
        var slots = table.getClass().getDeclaredField("instances");
        slots.setAccessible(true);
        synchronized (table) {
            return ((java.util.List<?>) slots.get(table)).stream().filter(java.util.Objects::nonNull).count();
        }
    }

    private static void lifetime(ScriptFixture env) throws Exception {
        long initial = luaSlots();
        var tracked = new ArrayList<WeakReference<Object>>();
        String name = "cycle.lua";
        env.write(name, SETUP);
        for (int i = 0; i < 200; i++) cycle(name, initial, tracked);
        // LAST intentionally retains a closed status for the editor until the file is removed.
        ScriptManager.delete(name);
        check(ScriptManager.last(name) == null, "stale execution in editor history");
        long live = tracked.size();
        for (int i = 0; i < 8 && live > 0; i++) {
            System.gc();
            Thread.sleep(25);
            live = tracked.stream().filter(r -> !r.refersTo(null)).count();
        }
        check(live == 0, "objects retained: " + live + " / " + tracked.size() + " "
            + tracked.stream().map(WeakReference::get).filter(java.util.Objects::nonNull)
                .map(o -> o.getClass().getSimpleName()).distinct().toList());
        System.out.println("Lifetime passed: 200 Execute/Clear cycles, LuaJava slots " + initial + " -> " + luaSlots()
            + ", retained " + live + "/" + tracked.size() + " weakly tracked objects");
    }

    private static void cycle(String name, long initial, ArrayList<WeakReference<Object>> tracked) throws Exception {
        var sc = ScriptManager.execute(name);
        sc.tick();
        var model = model(sc, 1);
        var event = SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace("cycle"));
        var sound = new LocalEffects.FollowingSound(event, mc.player, 1, 1, true);
        LocalEffects.playUi(sc, sound);
        var hooks = PacketHookApi.class.getDeclaredField("hooks");
        hooks.setAccessible(true);
        var current = (Object[]) hooks.get(null);
        check(luaSlots() > initial && current.length == 1 && PacketHookApi.owns(sc) && UiApi.owns(sc)
            && ModelApi.owns(sc) && LocalEffects.owns(sc), "cycle setup");
        for (var object : new Object[] {sc, sc.lua, current[0], map(UiApi.class, "ELEMENTS").values().iterator().next(),
                sound, model, model.mesh, ModelApi.attachments().iterator().next()})
            tracked.add(new WeakReference<>(object));
        ScriptManager.clear();
        closed(sc);
        var dispatch = LuaScript.class.getDeclaredField("dispatchRef");
        dispatch.setAccessible(true);
        check(dispatch.getInt(sc) == -1 && luaSlots() == initial && ((Object[]) hooks.get(null)).length == 0,
            "Lua references after Clear: " + initial + " -> " + luaSlots());
        check(model.unloaded && model.textures.isEmpty() && mc.getSoundManager().stopped == sound, "resources still active");
        mc.getSoundManager().stopped = null; // remove the double's assertion witness
    }

    private static void closed(LuaScript sc) throws Exception {
        check(sc.status() == LuaScript.Status.CLEARED && sc.lua == null && !sc.isClosing() && sc.memoryRef == -1
            && !PacketHookApi.owns(sc) && !LocalEffects.owns(sc) && !UiApi.owns(sc) && !ModelApi.owns(sc), "Clear failed: " + sc.name + " " + sc.status());
        check(ScriptManager.executions().isEmpty() && map(UiApi.class, "ELEMENTS").isEmpty()
            && !ModelApi.active() && ModelApi.attachments().isEmpty() && map(ModelApi.class, "MODELS").isEmpty()
            && map(LocalEffects.class, "EFFECTS").isEmpty() && mc.getSoundManager().listener == null, "resources after Clear");
    }
}
