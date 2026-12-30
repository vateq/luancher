package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Manual F9 command :selftest. Private singleplayer only. No user files are executed, no synthetic input,
 * no packets, no changes to the world or player. Only the diagnostic Lua state is closed at the end.
 */
final class SelfTest {
    private static SelfTest active;
    static final int TICKS = 40;
    private final ClientLevel world;
    private final LocalPlayer player;
    private final StringBuilder rows = new StringBuilder();
    private final LuaScript sc = new LuaScript("selftest-" + UUID.randomUUID() + ".lua", null, false);
    private final Instant started = Instant.now();
    private int tick, passed, failed;

    private SelfTest(Minecraft mc) {
        world = mc.level;
        player = mc.player;
        sc.profile = new ScriptDiagnostics();
    }

    private static boolean privateWorld(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        return mc.level != null && mc.player != null && mc.hasSingleplayerServer() && server != null && !server.isPublished();
    }

    static void request(Minecraft mc) {
        if (active != null) notice("A check is already running.");
        else if (!privateWorld(mc)) notice("Join a private singleplayer world first. Close LAN sharing before testing.");
        else {
            active = new SelfTest(mc);
            notice("Running read-only checks for 40 client ticks. Clear cancels.");
        }
    }

    static void cancel() {
        if (active != null) active.finish("CANCELLED");
    }

    static void tick(Minecraft mc) {
        var test = active;
        if (test == null) return;
        try {
            if (test.world != mc.level || test.player != mc.player || !privateWorld(mc)) {
                test.finish("CANCELLED - session changed");
                return;
            }
            test.advance(mc);
        } catch (Throwable failure) {
            test.failure("test runner", failure);
            test.finish("ABORTED");
        }
    }

    private static final String PROGRAM = """
        heartbeats, frames, elapsed = 0, 0, 0
        Services.RunService.Heartbeat:Connect(function() heartbeats = heartbeats + 1 end)
        Services.RunService.OnFrame:Connect(function(dt)
            assert(type(dt) == "number" and dt >= 0)
            frames, elapsed = frames + 1, elapsed + dt
        end)
        once("probe", function(value) probe = value end)
        spawn(function() waitTicks(2) resumed = true end)
        waitTicks(1)
        mainResumed = true
        """;

    private void advance(Minecraft mc) {
        tick++;
        if (tick == 1) {
            if (!sc.start(PROGRAM)) {
                failure("Lua startup", new IllegalStateException(sc.lastError()));
                finish("ABORTED");
                return;
            }
        }
        sc.tick();
        if (!sc.isRunning()) throw new IllegalStateException("Lua stopped: " + sc.lastError());
        switch (tick) {
            case 1 -> {
                sc.queue("probe", 123);
                lua("Lua sandbox", "assert(_VERSION=='Lua 5.1' and debug==nil and io==nil and java==nil and package==nil)");
                lua("version", "local n,p=Services.VersionService.GetRealVersion() assert(type(n)=='string' and p>0)");
            }
            case 2 -> lua("player position and health", """
                local p=Services.PlayerService
                local v=p.GetPosition()
                assert(type(v.X)=='number' and type(v.Y)=='number' and type(v.Z)=='number' and p.GetHealth()>=0)
                """);
            case 3 -> lua("world clock and dimension", """
                local w=Services.WorldService.GetInfo()
                assert(w.Singleplayer and type(w.Time)=='number' and type(w.Dimension)=='string' and type(w.IsRaining)=='boolean')
                """);
            case 4 -> lua("inventory and hotbar", """
                local i=Services.InventoryService
                local n=i.GetSelectedSlot()
                assert(n>=1 and n<=9 and type(i.GetInventory())=='table')
                """);
            case 5 -> lua("block snapshot", """
                local p=Services.PlayerService.GetBlockPosition()
                assert(Services.Blocks.GetBlock(p)~=nil)
                """);
            case 6 -> lua("camera", "assert(Services.CameraService.GetPosition()~=nil)");
            case 7 -> lua("player list", "assert(#Services.Players.GetPlayers()>0)");
            case 8 -> lua("hidden UI, selection and boolean value", """
                local new=Services.InstanceService.Create
                local box=new("TextBox")
                box.Text="hello"
                box:SelectText(4,2)
                local a,b,s=box:GetSelection()
                assert(a==4 and b==2 and s=="el")
                local toggle=new("Toggle")
                toggle.Value=true
                toggle.Value=false
                assert(toggle.Value==false)
                box:Destroy()
                toggle:Destroy()
                """);
            case 9 -> lua("protected call and scheduler", """
                local ok=pcall(function() error("expected") end)
                assert(not ok and resumed and mainResumed and probe==123 and heartbeats>=9)
                """);
            case 10 -> check("model parser and transform", SelfTest::model);
            case 11 -> lua("model API and anchors", """
                assert(type(Services.ModelService.Load)=='function')
                for _,p in ipairs({'Head','Body','LeftHand','RightHand','LeftLeg','RightLeg','Back'}) do
                    assert(Enum.BodyPart[p])
                end
                """);
            case 12 -> check("game interfaces", () -> {
                require((Object) mc instanceof dev.luancher.mod.mixin.MinecraftAccessor);
                require((Object) mc.gui.hud instanceof dev.luancher.mod.mixin.HudAccessor);
                require((Object) mc.particleEngine instanceof ParticleEvents.Installed);
                require((Object) player instanceof dev.luancher.mod.mixin.EntityAccessor);
            });
            case 13 -> check("screen metrics", () -> {
                var window = mc.getWindow();
                require(window.getGuiScale() > 0 && window.getGuiScaledWidth() > 0 && window.getGuiScaledHeight() > 0);
                require(Ui.width(mc.font, "Luancher") > 0);
            });
            case 14 -> lua("HUD title and timing", """
                local t=Services.TitleService
                local f,s,o=t.GetTimes()
                assert(type(t.GetTitle())=="string" and type(t.IsShowing())=="boolean")
                assert(type(f)=="number" and type(s)=="number" and type(o)=="number")
                """);
            case 15 -> lua("Lua viewport", "local size=Services.UserInputService.GetScreenSize() assert(size.X>0 and size.Y>0)");
            case 16 -> lua("event subscriptions", """
                local signals={
                    Services.RunService.ResourcesReloaded, Services.RunService.HudFrames,
                    Services.SoundService.OnSound, Services.RenderService.OnParticles,
                    Services.WorldService.LevelChanged, Services.WorldService.ChunkChanged,
                    Services.EntityService.EntityChanged, Services.Blocks.BlockEntityChanged
                }
                for i=1,8 do
                    local connection=signals[i]:Connect(function() end)
                    connection:Disconnect()
                end
                """);
            case 17 -> lua("vector and color values", """
                local v=Vector3.new(2,3,4) + Vector3.new(3,1,-1)
                local c=Color3.fromRGB(255,0,0)
                assert(v.X==5 and v.Y==4 and v.Z==3 and c.R==1 and c.G==0)
                """);
            case TICKS -> {
                lua("frame delivery", "assert(frames>0 and elapsed>0 and heartbeats>=39)");
                check("profiler and queue", () -> require(ScriptDiagnostics.memory(sc, sc.lua) > 0
                    && ScriptDiagnostics.snapshot(sc, sc.lua).get("Callbacks") instanceof java.util.List<?> list && !list.isEmpty() && sc.eventsDropped() == 0 && sc.lastError() == null));
                check("enabled engine features", () -> {
                    for (ClientFeature f : ClientFeature.values()) if (f.disabled())
                        throw new IllegalStateException(f.name() + " is disabled. See F9.");
                });
                finish("COMPLETE");
            }
        }
    }

    /** Parse one in-memory GLB triangle. The fixture has no URI, files, textures or GPU uploads. */
    private static void model() throws Exception {
        String json = """
            {"asset":{"version":"2.0"},"buffers":[{"byteLength":36}],
             "bufferViews":[{"buffer":0,"byteLength":36}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
             "nodes":[{"mesh":0,"translation":[2,0,0]}],"scenes":[{"nodes":[0]}],"scene":0}
            """;
        byte[] text = json.getBytes(StandardCharsets.US_ASCII);
        int size = (text.length + 3) & ~3;
        var glb = ByteBuffer.allocate(28 + size + 36).order(ByteOrder.LITTLE_ENDIAN);
        glb.putInt(0x46546C67).putInt(2).putInt(glb.capacity()).putInt(size).putInt(0x4E4F534A).put(text);
        while (glb.position() % 4 != 0) glb.put((byte) 32);
        glb.putInt(36).putInt(0x004E4942);
        for (float v : new float[]{0,0,0, 1,0,0, 0,1,0}) glb.putFloat(v);
        var mesh = new ModelMesh(ScriptManager.workspaceDir());
        new GlbReader(mesh).read(glb.array());
        require(mesh.triangles == 1 && mesh.min.x == 2 && mesh.max.x == 3);
    }

    private interface Check { void run() throws Exception; }
    private static void require(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected result");
    }

    private void lua(String label, String source) {
        check(label, () -> sc.lua.run(source));
    }

    private void check(String label, Check check) {
        try {
            check.run();
            rows.append("PASS  ").append(label).append('\n');
            passed++;
        } catch (Throwable ex) { failure(label, ex); }
    }

    private void failure(String label, Throwable ex) {
        if (ex instanceof VirtualMachineError fatal && !(fatal instanceof StackOverflowError)) throw fatal;
        failed++;
        rows.append("FAIL  ").append(label).append("  ").append(ex).append('\n');
    }

    private void finish(String reason) {
        active = null;
        check("isolated cleanup", () -> {
            sc.kill(null);
            require(sc.lua == null && !UiApi.owns(sc) && !ModelApi.owns(sc) && !LocalEffects.owns(sc));
        });
        long millis = java.time.Duration.between(started, Instant.now()).toMillis();
        String summary = reason + " | " + passed + " passed, " + failed + " failed | " + tick + " ticks | " + millis + " ms";
        String report = "Luancher self-test | " + started + "\n" + summary + "\n\n" + rows;
        String path = "workspace/" + sc.name.substring(0, sc.name.length() - 4) + ".txt";
        try {
            ScriptManager.disk().write(path, report, true);
            notice(summary + "\nReport: scripts/" + path);
        } catch (Exception ex) {
            LuaLog.local(LuaLog.Level.ERROR, "SelfTest", "Cannot save report: " + ex + "\n" + report);
        }
    }

    private static void notice(String text) { LuaLog.local(LuaLog.Level.INFO, "SelfTest", text); }
}
