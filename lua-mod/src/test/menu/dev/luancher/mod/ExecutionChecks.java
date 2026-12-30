package dev.luancher.mod;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Exercises the real Java and Lua lifecycles against data-only client doubles. */
final class ExecutionChecks {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final Map<String, LuaApi.Native> natives = new HashMap<>();

    static void run() throws Exception {
        ModsApi.register(natives);
        ActionApi.register(natives);
        ServicesApi.register(natives);
        HudApi.register(natives);
        ExtraApi.register(natives);
        Path file = Files.createTempFile(Path.of("."), "run-", ".lua");
        try {
            actions(file);
            handles(file);
            binds(file);
            mc.player = new LocalPlayer();
            mc.level = new ClientLevel();
            mc.gameMode = new MultiPlayerGameMode();
            mc.gui.menu = null;
            playerMods(file);
            replay(file);
            modes(file);
            gameContracts(file);
            oneShot(file);
            failure(file);
            taskErrorKeepsScript(file);
            TaskErrorChecks.run();
            localOverrides(file);
            LocalChangeChecks.run(file);
            EditorBreakpointChecks.run();
            EffectChecks.run(file);
            LevelChecks.run(file);
            FrameChecks.run(file);
            UiInputChecks.run(file);
            ClearChecks.run();
            SelfTestChecks.run();
        } finally {
            Files.deleteIfExists(file);
        }
        System.out.println("Execution checks passed: pending actions, handles, mode history, timed input, camera, tracking and world edits");
    }

    static LuaScript start(Path file, String source) throws Exception {
        Files.writeString(file, source);
        LuaScript sc = new LuaScript("run.lua", file, false);
        check(sc.start(), "start: " + sc.lastError());
        return sc;
    }

    static Object[] call(LuaScript sc, String key, Object... args) {
        var lua = sc.lua;
        check(lua.getTop() == 0, "expected empty Lua stack");
        try {
            for (var arg : args) LuaApi.pushValue(lua, arg);
            return natives.get(key).call(sc, lua);
        } finally { lua.setTop(0); }
    }

    private static void reject(Runnable fn, String message) {
        try { fn.run(); }
        catch (IllegalArgumentException | IllegalStateException ex) {
            check(ex.getMessage().contains(message), ex.getMessage());
            return;
        }
        throw new AssertionError("Expected rejection: " + message);
    }

    private static void replay(Path file) throws Exception {
        var replay = Events.class.getDeclaredField("REPLAY");
        replay.setAccessible(true);
        var kept = (Map<?, ?>) replay.get(null);
        int[] calls = {0};
        var sc = start(file, """
            local connection
            connection = Services.EventService.OnChat:Connect(function(_, e)
                e:Cancel()
                waitTicks(1)
                connection:Disconnect()
                assert(e:UnCancel())
            end)
            """);
        sc.tick();
        check(Events.fire("chat", true, () -> calls[0]++, Events.data("message", "hello")), "cancel chat");
        check(kept.size() == 1, "kept event");
        sc.tick();
        check(calls[0] == 1 && kept.isEmpty() && !Events.owns(sc), "last disconnect lost the cancelled event");
        sc.kill(null);
        for (int i = 0; i < 3; i++) {
            var once = start(file, "Services.EventService.OnChat:Once(function(_, e) e:Cancel() end)");
            once.tick();
            check(Events.fire("chat", true, () -> calls[0]++, Events.data("message", "hello")), "cancel once");
            check(!Events.owns(once) && kept.size() == 1, "one-shot replay");
            if (i == 0) once.finish();
            if (i == 1) once.kill(null);
            if (i == 2) {
                Events.leftHeldCancelled = true;
                ScriptManager.clear();
                check(!Events.leftHeldCancelled, "Clear left a cancelled click active");
                once.kill(null);
            }
            check(kept.isEmpty() && calls[0] == 1, "replay retained after execution end");
        }
        var first = start(file, "Services.EventService.OnChat:Once(function(_, e) e:Cancel() end)");
        var second = start(file, "Services.EventService.OnChat:Once(function(_, e) waitTicks(1) assert(e:UnCancel()) end)");
        first.tick();
        second.tick();
        check(Events.fire("chat", true, () -> calls[0]++, Events.data("message", "shared")), "shared event");
        first.finish();
        check(kept.size() == 1, "one recipient removed the other recipient's replay");
        second.tick();
        second.kill(null);
        check(calls[0] == 2 && kept.isEmpty(), "remaining recipient could not replay");
        System.out.println("Event replay checks passed: disconnect, shared Once, finish, kill and Clear");
    }

    private static void playerMods(Path file) throws Exception {
        var first = start(file, "");
        var other = start(file, "");
        check(LuaScript.BUDGET_NANOS == 100_000_000L, "user code budget changed");
        reject(() -> call(first, "playerSet", "timer", Double.POSITIVE_INFINITY), "finite number");
        reject(() -> call(first, "playerSet", "timer", 1e100), "finite number");
        var timer = new dev.luancher.mod.mixin.TimerMixin() {};
        var scale = timer.getClass().getSuperclass().getDeclaredMethod("luancher$timer", float.class);
        scale.setAccessible(true);
        call(first, "playerSet", "timer", 2);
        check((float) scale.invoke(timer, 50f) == 25 && (float) scale.invoke(timer, 100f) == 50, "timer lost vanilla rate");
        PlayerMods.set(first, "timer", Double.NaN);
        check((float) scale.invoke(timer, 50f) == 50, "invalid multiplier reached Minecraft");
        PlayerMods.clear("timer");
        call(first, "playerSet", "noFall", true);
        call(other, "playerSet", "fastPlace", true);
        first.finish();
        check(PlayerMods.noFall(), "one-shot value disappeared");
        var field = PlayerMods.class.getDeclaredField("MODS");
        field.setAccessible(true);
        var stored = ((Map<?, ?>) field.get(null)).get("noFall");
        for (var component : stored.getClass().getRecordComponents())
            check(component.getType().isPrimitive(), "player setting retained a script reference");
        other.kill(null);
        check(PlayerMods.noFall() && !PlayerMods.isSet("fastPlace"), "same-name execution cleanup");
        ScriptManager.clear();
        check(PlayerMods.describe().isEmpty(), "Clear left a one-shot player setting");
    }

    private static void actions(Path file) throws Exception {
        var first = start(file, "");
        var other = start(file, "");
        call(first, "serverConnect", "first.invalid");
        reject(() -> call(other, "serverConnect", "second.invalid"), "pending");
        check(ActionApi.lastServer.equals("first.invalid"), "rejected request changed the address");
        ScriptManager.clear();
        // stop() below is a counter on the test double. No game process or connection is opened.
        call(first, "gameQuit");
        reject(() -> call(first, "gameQuit"), "pending");
        other.kill(null);
        first.finish();
        ActionApi.startTick(mc);
        ActionApi.startTick(mc);
        check(mc.stops == 1, "first action must run exactly once after finish");
        var cleared = start(file, "");
        call(cleared, "gameQuit");
        ScriptManager.clear();
        ActionApi.startTick(mc);
        check(mc.stops == 1, "Clear must cancel pending actions");
        ClientFeature.ACTIONS.fail(new IllegalStateException("test action"));
        reject(() -> call(cleared, "gameQuit"), "disabled until Clear");
        ScriptManager.clear();
        cleared.kill(null);
    }

    private static void binds(Path file) throws Exception {
        var sc = start(file, """
            Services.BindService.CreateBind({bind="mouse1"})
            Services.BindService.CreateBind({bind="mouse1"})
            """);
        sc.tick();
        check(sc.watchedKeys.contains(-1), "bind did not register a key");
        sc.pressedKeys.add(-1);
        var lua = sc.lua;
        LuaApi.pushNatives(sc, lua);
        for (int i = 0; i < 2; i++) {
            lua.getField(-1, "watchKey");
            lua.push("mouse1");
            lua.push(false);
            lua.pCall(2, 1);
            check(lua.toBoolean(-1), "unbind failed");
            lua.pop(1);
            check(sc.watchedKeys.contains(-1) == (i == 0) && sc.pressedKeys.contains(-1) == (i == 0),
                "release only the last owner of a watched code");
        }
        lua.pop(1);
        sc.watchKey(-1, true);
        sc.watchKey(-2, true);
        call(sc, "watchAllKeys", true);
        sc.pressedKeys.addAll(sc.watchedKeys);
        sc.watchKey(-1, false);
        check(sc.pressedKeys.contains(-1), "global input lost the pressed state");
        call(sc, "watchAllKeys", false);
        check(sc.pressedKeys.size() == 1 && sc.pressedKeys.contains(-2), "global input left stale keys");
        sc.kill(null);
        check(sc.watchedKeys.isEmpty() && sc.pressedKeys.isEmpty(), "key subscriptions survived shutdown");
    }

    private static void handles(Path file) throws Exception {
        var field = ModsApi.class.getDeclaredField("HANDLES");
        field.setAccessible(true);
        var handles = (Map<?, ?>) field.get(null);
        var a = start(file, "");
        var b = start(file, "");
        Object list = call(a, "modNew", "java.util.ArrayList", "[]")[1];
        Object obj = call(a, "modNew", "java.lang.StringBuilder", "[]")[1];
        Object cls = call(b, "modClass", "java.lang.String")[0];
        String args = "[{\"__h\":" + obj + "}]";
        call(a, "modCall", list, "add", args);
        call(a, "modItems", list);
        check(handles.size() == 4, "nested result did not create an owned handle");
        reject(() -> call(b, "modObjInfo", obj), "gone");
        reject(() -> call(b, "modCall", "java.util.Objects", "requireNonNull", args), "does not take");
        call(b, "modRelease", list);
        call(a, "modObjInfo", list);
        a.finish();
        check(handles.size() == 1 && handles.containsKey(cls), "closed Lua still owns handles");
        call(b, "modObjInfo", cls);
        call(b, "modRelease", cls);
        check(handles.isEmpty(), "manual release");
        call(b, "modClass", "java.lang.String");
        ScriptManager.clear();
        check(handles.isEmpty(), "global sweep for unregistered executions");
        b.kill(null);
        var c = start(file, "");
        call(c, "modClass", "java.lang.String");
        c.kill(null);
        check(handles.isEmpty(), "kill released handles");
        var bulk = start(file, "");
        var handle = ModsApi.class.getDeclaredMethod("handle", LuaScript.class, Object.class);
        handle.setAccessible(true);
        var oldest = handle.invoke(null, bulk, new Object());
        for (int i = 0; i < 50_000; i++) handle.invoke(null, bulk, new Object());
        check(handles.size() == 50_000 && !handles.containsKey(oldest), "global object limit");
        bulk.finish();
        check(handles.isEmpty(), "full handle cache retained objects after finish");
    }

    private static void modes(Path file) throws Exception {
        var sc = start(file, "");
        var game = mc.gameMode;
        game.setLocalMode(GameType.ADVENTURE, GameType.SURVIVAL);
        Ghost.setMode(sc, GameType.CREATIVE);
        Ghost.setMode(sc, GameType.SPECTATOR);
        ScriptManager.clear();
        check(game.getPlayerMode() == GameType.ADVENTURE && game.getPreviousPlayerMode() == GameType.SURVIVAL,
            "restore initial current and previous modes");
        Ghost.setMode(sc, GameType.CREATIVE);
        Ghost.setName(sc, "Temporary");
        call(sc, "ghostClear");
        check(game.getPlayerMode() == GameType.ADVENTURE && Ghost.name == null, "GhostService.Clear");
        Ghost.setMode(sc, GameType.CREATIVE);
        game.setLocalMode(GameType.SPECTATOR);
        int writes = game.writes;
        ScriptManager.clear();
        check(game.writes == writes && game.getPlayerMode() == GameType.SPECTATOR, "server change");
        Ghost.setMode(sc, GameType.CREATIVE);
        game.setLocalMode(GameType.CREATIVE);
        writes = game.writes;
        ScriptManager.clear();
        check(game.writes == writes, "server confirmed the same mode");
        Ghost.setMode(sc, GameType.ADVENTURE);
        game.setLocalMode(GameType.ADVENTURE, GameType.CREATIVE);
        writes = game.writes;
        ScriptManager.clear();
        check(game.writes == writes, "authoritative respawn");
        Ghost.setMode(sc, GameType.CREATIVE);
        mc.gameMode = new MultiPlayerGameMode();
        mc.gameMode.setLocalMode(GameType.CREATIVE);
        ScriptManager.clear();
        check(mc.gameMode.writes == 1, "do not write into a replacement session");
        Ghost.setName(sc, "Temporary");
        Ghost.setMode(sc, GameType.ADVENTURE);
        Ghost.forget();
        ScriptManager.clear();
        check(Ghost.name == null && mc.gameMode.writes == 2, "disconnect must forget, not write");
        sc.kill(null);
    }

    private static void gameContracts(Path file) throws Exception {
        var speed = net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED;
        check(speed.value() != null && !speed.equals(net.minecraft.world.entity.ai.attributes.Attributes.GRAVITY), "attribute holders");
        var jump = com.mojang.blaze3d.platform.InputConstants.getKey("key.keyboard.space");
        check(jump == com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD.getOrCreate(32)
            && com.mojang.blaze3d.platform.InputConstants.getKey("key.mouse.right").getValue() == 3, "key identity");
        KeyMapping.click(jump);
        check(mc.options.keyJump.consumeClick() && !mc.options.keyJump.consumeClick(), "click count");
        var inv = mc.player.getInventory();
        inv.setSelectedSlot(8);
        reject(() -> inv.setSelectedSlot(9), "Invalid selected slot");
        check(inv.getSelectedSlot() == 8, "selected slot lost on rejection");
        inv.setSelectedSlot(0);
        var dummy = new LocalPlayer();
        dummy.setId(42);
        dummy.snapTo(0, -3.1, 2.5, 401, 405);
        dummy.setYRot(Float.NaN);
        check(dummy.yRotO == 401 && dummy.getYRot() == 401 && dummy.getXRot() == 45 && dummy.blockPosition().getY() == -4, "snapTo");
        mc.level.addEntity(dummy);
        check(mc.level.players().contains(dummy) && mc.level.getEntity(dummy.getUUID()) == dummy, "missing client player");
        mc.level.removeEntity(42, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        check(dummy.isRemoved() && !mc.level.players().contains(dummy), "removed player still loaded");
        check(inv.getContainerSize() == 43 && inv.getItem(43) == ItemStack.EMPTY, "equipment bounds");
        var slot = new ItemStack(1);
        check(!ItemStack.matches(slot, new ItemStack(new net.minecraft.world.item.Item(), 1))
            && ItemStack.matches(slot, slot.copy()) && ItemStack.EMPTY.getItem() != null, "item identity");
        inv.setItem(42, slot);
        check(inv.getItem(42) == slot && ItemStack.EMPTY.copy() == ItemStack.EMPTY, "equipment and empty item identity");
        inv.setItem(42, ItemStack.EMPTY);
        var sc = start(file, "");
        var outside = new BlockPos(0, 320, 0);
        check(mc.level.getBlockState(outside) == net.minecraft.world.level.block.Blocks.VOID_AIR.defaultBlockState(), "out of world state");
        reject(() -> WorldEdits.ghostBlock(sc, outside, new BlockState(false)), "rejected the local block");
        check(ResourceChecks.map(WorldEdits.class, "edits").isEmpty(), "retained a rejected block");
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        check(air == net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), "unstable air state");
        WorldEdits.ghostBlock(sc, BlockPos.ZERO, air);
        WorldEdits.ghostBlock(sc, BlockPos.ZERO, air);
        check(!mc.level.setBlock(BlockPos.ZERO, air, 3), "unchanged block returned success");
        sc.kill(null);
        check(!mc.level.state.isAir(), "unchanged block lost original");
    }

    private static void oneShot(Path file) throws Exception {
        mc.gameMode = new MultiPlayerGameMode();
        var original = mc.level.state;
        var sc = start(file, """
            Services.ActionService.Press("space", 2)
            Services.CameraService.SetRotation(90, 15, 2)
            Services.GhostService.SetName("Local")
            Services.GhostService.SetGamemode("creative")
            """);
        Controls.press(sc, "jump", 40);
        EntityData.glow(sc, 3, java.util.UUID.randomUUID(), true);
        EntityData.glowColor(sc, 3, 0x123456);
        check(Boolean.TRUE.equals(call(sc, "blockDelete", 0, 0, 0)[0]), "block deletion");
        WorldEdits.ghostBlock(sc, BlockPos.ZERO, new BlockState(false));
        for (int i = 0; i < 10; i++) {
            sc.tick();
            Controls.tick();
            check(sc.lastError() == null, "one-shot: " + sc.lastError());
        }
        check(sc.status() == LuaScript.Status.FINISHED && sc.lua == null, "automatic finish");
        check(mc.options.keyJump.down && Controls.heldCount() == 1 && KeyMapping.simulated && Controls.simulatedDown(32),
            "timed actions ended with the VM");
        Controls.frame();
        check(Controls.cameraMoving() && mc.player.getYRot() > 0 && mc.player.getYRot() < 90, "camera must advance after finish");
        check(!EntityData.ownsGlow(sc) && Combat.GLOW_COLORS.get(3) == 0x123456, "glow tied to closed VM");
        check(mc.level.state != original && WorldEdits.DELETED.size() == 1 && !mc.level.state.isAir(), "world edit lost");
        check("Local".equals(Ghost.name) && mc.gameMode.getPlayerMode() == GameType.CREATIVE, "local overrides lost");
        ScriptManager.clear();
        check(!mc.options.keyJump.down && Controls.heldCount() == 0 && !KeyMapping.simulated && !Controls.simulatedDown(32),
            "held keys survived Clear");
        check(!EntityData.GLOWING.containsKey(3) && !Combat.GLOW_COLORS.containsKey(3), "glow survived Clear");
        check(!Controls.cameraMoving() && Ghost.name == null && mc.gameMode.getPlayerMode() == GameType.SURVIVAL, "camera or ghost survived Clear");
        check(mc.level.state == original && WorldEdits.DELETED.isEmpty(), "original block not restored");

        var track = start(file, "");
        Controls.startTrack(track, 7, 1, false);
        Controls.press(track, "jump", 40);
        for (int i = 0; i < 40; i++) {
            track.tick();
            Controls.tick();
            check(mc.options.keyJump.down == (i < 39), "wrong timed press duration at tick " + (i + 1));
        }
        check(!track.isRunning() && Controls.tracking(), "tracking stopped with the VM");
        ScriptManager.clear();
        check(!Controls.tracking(), "tracking survived Clear");
    }

    // As in 0.6.0, one failing callback or task is logged and the rest of the script keeps running.
    private static void taskErrorKeepsScript(Path file) throws Exception {
        var sc = start(file, """
            spawn(function() error("one task") end)
            Services.RunService.Heartbeat:Connect(function() error("one callback") end)
            while true do wait() end
            """);
        for (int i = 0; i < 10; i++) sc.tick();
        check(sc.isRunning(), "a task error ended the whole script");
        sc.kill(null);
    }

    private static void localOverrides(Path file) throws Exception {
        var inv = mc.player.getInventory();
        var pos = BlockPos.ZERO;
        var original = mc.level.state;
        var first = start(file, "");
        var bad = start(file, "error('slot rollback')");
        inv.setItem(0, new ItemStack(1));
        Ghost.showItem(first, mc.player, 0, new ItemStack(2));
        Ghost.showItem(bad, mc.player, 0, new ItemStack(3));
        first.finish();
        for (int i = 0; i < 10 && bad.isRunning(); i++) bad.tick();
        check(bad.status() == LuaScript.Status.ERROR, "expected script error");
        var failures = new java.util.ArrayList<String>();
        if (inv.getItem(0).value() != 2) failures.add("failure kept bad item");
        var editor = start(file, "");
        var replacement = new BlockState(false);
        check(WorldEdits.delete(editor, pos), "delete");
        WorldEdits.ghostBlock(editor, pos, replacement);
        check(WorldEdits.undelete(editor, pos), "undelete");
        if (mc.level.state != replacement) failures.add("undelete hid newer block");
        editor.finish();
        ScriptManager.clear();
        check(inv.getItem(0).value() == 1 && mc.level.state == original, "Clear after undelete");
        var late = start(file, "");
        WorldEdits.ghostBlock(late, pos, replacement);
        var server = new BlockState(false);
        mc.level.state = server;
        late.kill(null);
        ScriptManager.clear();
        if (mc.level.state != server) failures.add("Clear overwrote server block");
        check(failures.isEmpty(), String.join(", ", failures));
        var older = start(file, "");
        var newer = start(file, "");
        Ghost.showItem(older, mc.player, 0, new ItemStack(4));
        Ghost.showItem(newer, mc.player, 0, new ItemStack(5));
        older.kill(null);
        check(inv.getItem(0).value() == 5, "older rollback removed newer item");
        inv.setItem(0, new ItemStack(6));
        Ghost.showItem(newer, mc.player, 0, new ItemStack(7));
        newer.finish();
        check(inv.getItem(0).value() == 7, "finished item");
        ScriptManager.clear();
        check(inv.getItem(0).value() == 6, "server baseline");
        var empty = start(file, "");
        Ghost.showItem(empty, mc.player, 0, ItemStack.EMPTY);
        inv.setItem(0, ItemStack.EMPTY);
        empty.kill(null);
        check(inv.getItem(0) == ItemStack.EMPTY, "server cleared slot");
    }

    private static void failure(Path file) throws Exception {
        var original = mc.level.state;
        var survivor = start(file, "log.error('deliberate log, no exception')");
        var bad = start(file, """
            Services.ActionService.Press("space", 2)
            Services.CameraService.SetRotation(120, 35, 1)
            Services.GhostService.SetName("Temporary")
            Services.GhostService.SetGamemode("spectator")
            error("intentional failure")
            """);
        var firstGhost = new BlockState(false);
        var pos = new BlockPos(3, 0, 0);
        call(survivor, "blockHighlight", 3, 0, 0, 11);
        call(bad, "blockHighlight", 3, 0, 0, 22);
        WorldEdits.highlight(bad, WorldEdits.ENTITY_HIGHLIGHTS, 1, 42);
        call(survivor, "blockSetTransparency", 3, 0, 0, 0.25);
        call(bad, "blockSetTransparency", 3, 0, 0, 0.75);
        int ghostId = WorldEdits.ghostEntity(bad, new net.minecraft.world.entity.Entity());
        check(mc.level.getEntity(ghostId) != null && WorldEdits.transparency(pos) == 0.75, "world effects not applied");
        var entity = java.util.UUID.randomUUID();
        Ghost.setName(survivor, "Persistent");
        Ghost.setMode(survivor, GameType.CREATIVE);
        EntityData.glow(survivor, 1, entity, true);
        EntityData.glowColor(survivor, 1, 21);
        WorldEdits.ghostBlock(survivor, BlockPos.ZERO, firstGhost);
        Controls.press(bad, "jump", 40);
        EntityData.glow(bad, 1, entity, true);
        EntityData.glowColor(bad, 1, 42);
        check(WorldEdits.delete(bad, BlockPos.ZERO), "delete previous ghost");
        WorldEdits.ghostBlock(bad, BlockPos.ZERO, new BlockState(false));
        call(bad, "modClass", "java.lang.String");
        for (int i = 0; i < 10; i++) {
            survivor.tick();
            bad.tick();
        }
        check(survivor.status() == LuaScript.Status.FINISHED, "log.error must not roll back a successful run");
        check(bad.status() == LuaScript.Status.ERROR && bad.lua == null && !bad.hasModHandles, "uncaught error cleanup");
        check(!mc.options.keyJump.down && !KeyMapping.simulated && !Controls.cameraMoving(), "failed execution kept controls");
        check("Persistent".equals(Ghost.name) && mc.gameMode.getPlayerMode() == GameType.CREATIVE, "restore earlier local overrides");
        check(Combat.GLOW_COLORS.get(1) == 21 && !EntityData.ownsGlow(survivor), "restore earlier glow without retaining owner");
        check(WorldEdits.BLOCK_HIGHLIGHTS.get(pos.asLong()).lastEntry().getValue() == 11
            && WorldEdits.ENTITY_HIGHLIGHTS.isEmpty() && WorldEdits.transparency(pos) == 0.25, "restore earlier visual overrides");
        check(mc.level.getEntity(ghostId) == null && WorldEdits.GHOST_ENTITIES.isEmpty(), "failed execution kept a ghost entity");
        check(mc.level.state == firstGhost && WorldEdits.DELETED.isEmpty(), "restore earlier ghost block");
        ScriptManager.clear();
        check(WorldEdits.BLOCK_HIGHLIGHTS.isEmpty() && WorldEdits.transparency(pos) == 0, "visual overrides survived Clear");
        check(mc.level.state == original && Ghost.name == null && mc.gameMode.getPlayerMode() == GameType.SURVIVAL, "Clear after failure");
    }

    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
