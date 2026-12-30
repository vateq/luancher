package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Real Lua, lifecycle methods, importer worker and resource registries. No live entities, GPU, input or audio. */
final class ResourceChecks {
    static void run() throws Exception {
        Path dir = Files.createTempDirectory(Path.of(".").toAbsolutePath().normalize(), "clear-");
        Path obj = dir.resolve("triangle.obj"), file = dir.resolve("test.lua");
        try {
            Files.writeString(obj, "v 0 0 0\nv 0 1 0\nv 1 0 0\nf 1 2 3\n");
            Files.writeString(file, """
                local ui = Services.InstanceService.Create("ScrollingFrame")
                Services.InstanceService.Create("TextLabel", ui)
                Services.BindService.CreateBind({bind="mouse1"})
                Services.SoundService.OnSound:Connect(function() end)
                Services.RunService.HudFrames:Connect(function() end)
                Services.RenderService.OnParticles:Connect(function() end)
                """);
            for (String exit : List.of("finish", "kill", "clear", "callback")) exercise(exit, dir, file);
            Files.writeString(file, "local n = 1");
            var idle = new LuaScript("test.lua", file, false);
            check(idle.start(), idle.lastError());
            for (int i = 0; i < 10; i++) idle.tick();
            check(idle.status() == LuaScript.Status.FINISHED && idle.lua == null, "automatic finish");
            ScriptManager.clear();
            System.out.println("Resource checks passed: finish, kill, global Clear, Clear during callback, automatic finish and repeated Clear");
        } finally {
            Files.deleteIfExists(obj);
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }

    private static void exercise(String exit, Path dir, Path file) throws Exception {
        var sc = new LuaScript("test.lua", file, false);
        var mc = Minecraft.getInstance();
        check(sc.start(), "Lua start: " + sc.lastError());
        sc.tick();
        check(sc.isRunning() && sc.lastError() == null, "Lua tick: " + sc.lastError());
        check(UiApi.owns(sc) && sc.watchedKeys.contains(-1), "UI and bind");
        if (exit.equals("clear")) {
            var lua = sc.lua;
            lua.newTable();
            lua.push(true);
            lua.setField(-2, "fitEquipment");
            lua.push(true);
            lua.setField(-2, "hideWhenSleeping");
            var opts = ModelApi.Options.DEFAULT.update(lua, 1);
            check(opts.fitEquipment() && opts.hideWhenSleeping() && opts.hideInFirstPerson(), "Lua model flags");
            lua.push("bad");
            lua.setField(-2, "fitEquipment");
            try {
                opts.update(lua, 1);
                throw new AssertionError("invalid equipment option");
            } catch (IllegalArgumentException ex) { check(ex.getMessage().contains("fitEquipment"), "option error"); }
            check(lua.getTop() == 1, "model flag leaked Lua values");
            lua.pop(1);
            // Bypass quadratic parent validation to exercise teardown near the real 5000-element limit.
            var elements = map(UiApi.class, "ELEMENTS");
            UiApi.El parent = null;
            for (int i = 1; i <= 4900; i++) {
                var child = new UiApi.El(-i, sc, "Frame");
                child.parent = parent;
                if (parent != null) parent.children.add(child);
                elements.put(-i, child);
                parent = child;
            }
        }
        check(ParticleEvents.active(), "Lua particle subscription");
        check(mc.getSoundManager().listener != null && map(ClientViewApi.class, "HUD").containsKey(sc), "listeners");
        var sound = (SoundInstance) Proxy.newProxyInstance(SoundInstance.class.getClassLoader(),
            new Class<?>[]{SoundInstance.class}, (proxy, method, args) -> { throw new AssertionError(method); });
        var particle = new Particle();
        LocalEffects.add(new LocalEffects.Effect(sc, sound, null));
        LocalEffects.add(new LocalEffects.Effect(sc, null, particle));
        WorldEvents.watch(sc, BlockPos.ZERO, null);
        WorldEvents.listen(sc, "worldChunk", true);
        UUID entity = UUID.randomUUID();
        EntityData.glow(sc, 7, entity, true);
        EntityData.glowColor(sc, 7, 0xabcdef);
        var model = new ModelApi.Asset(sc, ModelMesh.load(dir, "triangle.obj"));
        var tex = Identifier.withDefaultNamespace("offline/" + exit);
        model.textures.add(new ModelApi.Texture(0, tex));
        map(ModelApi.class, "MODELS").put(1, model);
        map(ModelApi.class, "ATTACHED").put(2, new ModelApi.Attachment(model, entity, ModelApi.Part.Head, ModelApi.Options.DEFAULT));
        var rendering = ModelApi.class.getDeclaredField("active");
        rendering.setAccessible(true);
        rendering.setBoolean(null, true);
        check(ModelApi.owns(sc) && LocalEffects.owns(sc) && EntityData.ownsGlow(sc)
            && EntityData.GLOWING.containsKey(7) && Combat.GLOW_COLORS.containsKey(7), "resource setup");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var task = new FutureTask<ModelMesh>(() -> {
            entered.countDown();
            try { release.await(); }
            catch (InterruptedException cancelled) { interrupted.countDown(); throw cancelled; }
            return ModelMesh.load(dir, "triangle.obj");
        });
        int job = ModelImports.submit(sc, "triangle.obj", task);
        try {
            check(entered.await(3, TimeUnit.SECONDS) && ModelImports.poll(sc, job) == null, "import running");
            switch (exit) {
                case "finish" -> sc.finish();
                case "kill" -> sc.kill(null);
                case "clear", "callback" -> {
                    var executions = ScriptManager.class.getDeclaredField("EXECUTIONS");
                    executions.setAccessible(true);
                    @SuppressWarnings("unchecked") var active = (List<LuaScript>) executions.get(null);
                    active.add(sc);
                    if (exit.equals("callback")) {
                        boolean[] deferred = {false};
                        sc.lua.push((party.iroiro.luajava.JFunction) l -> {
                            ScriptManager.clear();
                            deferred[0] = sc.isClosing() && sc.lua != null;
                            return 0;
                        });
                        sc.lua.setGlobal("clearInCallback");
                        sc.eval("clearInCallback()");
                        check(deferred[0] && !sc.isClosing(), "close Lua only after returning from the native call");
                    } else ScriptManager.clear();
                    check(active.isEmpty(), "active list");
                }
            }
            check(task.isCancelled() && interrupted.await(3, TimeUnit.SECONDS)
                && !map(ModelImports.class, "JOBS").containsKey(job), "cancel running import");
        } finally { release.countDown(); }
        if (exit.equals("finish")) check(ModelApi.active() && !model.unloaded && model.texture(0) == tex && model.owner == null,
            "attached model must survive finish without retaining its owner");
        if (exit.equals("finish"))
            check(particle.isAlive() && mc.getSoundManager().stopped != sound && !LocalEffects.owns(sc), "effect lifetime");
        else check(!particle.isAlive() && mc.getSoundManager().stopped == sound && !LocalEffects.owns(sc), "particles and sound");
        check(!ParticleEvents.active() && mc.getSoundManager().listener == null
            && !map(ClientViewApi.class, "HUD").containsKey(sc), "local listeners");
        check(!map(WorldEvents.class, "WATCHES").containsKey(sc)
            && map(WorldEvents.class, "LISTENERS").values().stream().noneMatch(v -> ((Set<?>)v).contains(sc)), "watches");
        check(!EntityData.ownsGlow(sc), "glow retained closed VM");
        if (exit.equals("finish")) {
            check(EntityData.GLOWING.containsKey(7) && Combat.GLOW_COLORS.get(7) == 0xabcdef, "finished glow");
            ScriptManager.clear();
        }
        check(!ModelApi.active() && model.unloaded && model.texture(0) == null && model.textures.isEmpty() && !ModelApi.owns(sc)
            && mc.getTextureManager().released == tex && map(ModelApi.class, "MODELS").isEmpty(), "models and textures");
        check(!particle.isAlive() && mc.getSoundManager().stopped == sound, "Clear after finished effects");
        check(!EntityData.GLOWING.containsKey(7) && !Combat.GLOW_COLORS.containsKey(7), "glow survived Clear");
        check(!UiApi.owns(sc) && !sc.isRunning() && sc.lua == null && sc.watchedKeys.isEmpty(), "Lua, UI and binds");
    }

    @SuppressWarnings("unchecked")
    static Map<Object, Object> map(Class<?> type, String key) throws Exception {
        var field = type.getDeclaredField(key);
        field.setAccessible(true);
        return (Map<Object, Object>) field.get(null);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
