package dev.luancher.mod;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** End-to-end public service calls with real Java subscriptions, LuaScript events and ModelRig clocks. */
public final class RoundNineChecks {
    private static void set(LuaScript owner, String name, Object value) throws Exception {
        var field = LuaScript.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private static Object field(Class<?> owner, String name) {
        return ClientReads.field(owner, null, name);
    }

    private static void snapshots() {
        var natives = new HashMap<String,LuaApi.Native>();
        AreaReads.register(natives);
        var modifiers = new ArrayList<Object>();
        var value = new AttributeModifier(Identifier.parse("test:bonus"), 0.125, AttributeModifier.Operation.ADD_VALUE);
        if (!AreaReads.appendModifiers(modifiers, "test:speed", Collections.nCopies(64, value))
            || AreaReads.appendModifiers(modifiers, "test:speed", List.of(value)) || modifiers.size() != 64)
            throw new AssertionError("modifier limit");
        var box = WorldData.area(-3, 0, 0, 1, 2, 1);
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            for (String name : List.of("chunkSections", "entityCollisions", "modifierIndex")) {
                var out = natives.get(name).call(null, lua);
                if (out[0] != null || (!name.equals("modifierIndex") && !"no_world".equals(out[1])))
                    throw new AssertionError(name);
            }
            LuaApi.pushValue(lua, Map.of("modifiers", modifiers,
                "collision", AreaReads.collision(ClientReads.entityRow(12, "uuid", "test:boat"), box),
                "section", AreaReads.section(-2, false, true, true, false, List.of("test:biome"))));
            lua.setGlobal("data");
            lua.run("""
                local m, c, s = data.modifiers[64], data.collision, data.section
                assert(m.Attribute == "test:speed" and m.Id == "test:bonus" and m.Amount == 0.125 and m.Operation == "ADD_VALUE")
                assert(s.SectionY == -2 and s.MinY == -32 and s.MaxY == -17 and s.Biomes[1] == "test:biome")
                assert(s.HasFluid and not s.OnlyAir and s.RandomBlockTicks and not s.RandomFluidTicks)
                assert(c.Id == 12 and c.UUID == "uuid" and c.MinX == -3 and c.MaxY == 2)
                """);
        }
        System.out.println("PASS no-world area reads, modifier cap and Lua snapshot fields");
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        snapshots();
        var root = Path.of(System.getProperty("worktree"));
        var obj = Files.createTempFile(Path.of(".").toAbsolutePath().normalize(), "rig-", ".obj");
        var owner = new LuaScript("frames.lua", obj, false);
        var lua = new Lua51();
        owner.lua = lua;
        try {
            // Supply a CPU-only mesh instead of allocating a texture on a graphics device.
            Files.writeString(obj, "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
            var mesh = ModelMesh.load(obj.getParent(), obj.getFileName().toString());
            mesh.rig = new ModelRig(new ModelRig.Node[0], new int[0], new ModelRig.Joint[0],
                List.of(new ModelRig.Clip("Hat", 2, List.of()), new ModelRig.Clip("Zero", 0, List.of())));
            var asset = new ModelApi.Asset(owner, mesh);
            var models = (Map<Integer,ModelApi.Asset>) field(ModelApi.class, "MODELS");
            models.put(7, asset);
            set(owner, "status", LuaScript.Status.RUNNING);
            // Match LuaScript's idle state during fixture setup. Real deliveries set their own budgets.
            set(owner, "deadline", Long.MAX_VALUE);
            lua.openLibraries();
            lua.getGlobal("collectgarbage");
            set(owner, "memoryRef", lua.ref());
            LuaApi.pushNatives(owner, lua);
            lua.setGlobal("N");
            lua.push(Files.readString(root.resolve("lua-mod/src/main/resources/assets/luancher/lua/prelude.lua")));
            lua.setGlobal("PRELUDE");
            lua.run("""
                N.modelLoad = function()
                  return true, {id=7,name="hat.glb",vertices=3,triangles=1,minX=0,minY=0,minZ=0,maxX=1,maxY=1,maxZ=0}
                end
                dispatch = assert(loadstring(PRELUDE))(N, [[
                  local run = Services.RunService
                  run.OnFrame:Once(function(dt) seconds = dt end)
                  run.ResourcesReloaded:Connect(function(n) generation = n end)
                  model = Services.ModelService.Load("hat.glb")
                  assert(not model:GetAnimationProgress())
                  ended = model:GetAnimationEndedSignal()
                  ended:Once(function(name)
                    clip = name
                    progress = model:GetAnimationProgress()
                  end)
                  model:PlayAnimation("Hat", false, 0)
                ]], "frames.lua", false)
                """);
            lua.getGlobal("dispatch");
            set(owner, "dispatchRef", lua.ref());
            owner.tick();
            if (owner.lastError() != null) throw new AssertionError(owner.lastError());
            ClientViewApi.rendered(12_500_000);
            ClientViewApi.rendered(25_000_000);
            ClientViewApi.resourcesReloaded();
            lua.run("""
                assert(math.abs(seconds - 0.0125) < 1e-8 and generation == nil)
                local p = model:GetAnimationProgress()
                assert(p.Time == 0 and p.Duration == 2 and p.Progress == 0 and p.Speed == 0)
                assert(p.Playing == false and p.Finished == false and p.Loop == false)
                model:PlayAnimation("Zero", false)
                """);
            ModelApi.tick();
            ModelApi.tick();
            lua.run("assert(clip == nil)");
            owner.tick();
            lua.run("""
                assert(type(generation) == "number" and generation == 1 and clip == "Zero")
                assert(progress.Name == clip and progress.Finished and progress.Progress == 1)
                assert(not ended:HasConnections())
                model:StopAnimation()
                assert(model:GetAnimationProgress() == nil)
                ended:Connect(function() error("late completion") end)
                model:PlayAnimation("Zero", false)
                """);
            ModelApi.tick();
            lua.run("model:Unload() assert(not ended:HasConnections())");
            owner.tick();
            if (owner.lastError() != null || !models.isEmpty() || !asset.unloaded)
                throw new AssertionError("event after Unload: " + owner.lastError());
            lua.run("Services.RunService.OnFrame:Connect(function() end)");
        } finally {
            owner.kill(null);
            Files.deleteIfExists(obj);
        }
        for (String name : List.of("RELOADS", "FRAMES"))
            if (!((Set<?>) field(ClientViewApi.class, name)).isEmpty()) throw new AssertionError(name);
        if (!((Map<?,?>) field(ModelApi.class, "END_LISTENERS")).isEmpty()) throw new AssertionError("end listener");
        System.out.println("PASS real Java to Lua frame, reload, model progress, end, Unload and Clear");
    }
}
