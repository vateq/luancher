package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;

import static dev.luancher.mod.ExecutionChecks.*;

/** One matrix for all local changes. 0 = base, 1/2 = script, 3 = authoritative replacement.
 * Sounds and models have separate handles, so their cells count the surviving instances. */
final class LocalChangeChecks {
    private static final Minecraft mc = Minecraft.getInstance();
    private final BlockState[] blocks = {mc.level.state, new BlockState(false), new BlockState(false), new BlockState(false)};
    private final GameType[] modes = {GameType.SURVIVAL, GameType.CREATIVE, GameType.SPECTATOR, GameType.ADVENTURE};
    private final UUID target = mc.player.getUUID();
    private final ModelMesh mesh;
    private final Map<Object, Object> effects;
    private String barId;

    private record Row(String name, IntSupplier current, int finish, int two, int error, int clear, int world, int server) {
        void verify(String phase, int expected) {
            int value = current.getAsInt();
            check(value == expected, name + " after " + phase + ": expected " + expected + ", got " + value);
        }
    }

    private List<Row> matrix() {
        return List.of(
            new Row("block", () -> index(blocks, mc.level.state),                 1, 2, 1, 0, 3, 3),
            new Row("entity glow", () -> Combat.GLOW_COLORS.getOrDefault(7, 0),   1, 2, 1, 0, 0, 0),
            new Row("hitbox", () -> Hitboxes.VISIBLE.getOrDefault(7, 0),          1, 2, 1, 0, 0, 0),
            new Row("X-ray", () -> XRay.xray ? 1 : 0,                             1, 0, 1, 0, 1, 1),
            new Row("inventory", () -> mc.player.getInventory().getItem(0).value(),1, 2, 1, 0, 3, 3),
            new Row("name", () -> Ghost.name == null ? 0 : Integer.parseInt(Ghost.name),
                                                                                 1, 2, 1, 0, 1, 1),
            new Row("mode", () -> index(modes, mc.gameMode.getPlayerMode()),     1, 2, 1, 0, 3, 3),
            new Row("time (read only)", () -> (int) mc.level.getDefaultClockTime(),
                                                                                 0, 0, 0, 0, 3, 3),
            new Row("weather (read only)", () -> mc.level.isRaining() ? 3 : 0,    0, 0, 0, 0, 3, 3),
            new Row("rotation", () -> (int) mc.player.getYRot(),                  1, 2, 1, 0, 3, 3),
            new Row("zoom", () -> (int) CameraMods.zoom - 1,                      1, 2, 1, 0, 1, 1),
            new Row("freecam", () -> CameraMods.freecam ? (int) CameraMods.x : 0, 1, 2, 1, 0, 0, 1),
            new Row("HUD title", () -> label(mc.gui.hud.luancher$title()),        1, 2, 1, 0, 1, 3),
            new Row("HUD switch", () -> HudApi.hideTitle ? 1 : 0,                 1, 0, 1, 0, 1, 1),
            new Row("sidebar", () -> label(sidebar().getDisplayName()),           1, 2, 1, 0, 3, 3),
            new Row("boss bar", this::bar,                                        1, 2, 1, 0, 1, 3),
            new Row("notifications", () -> ServicesApi.NOTIFICATIONS.size(),      1, 2, 1, 0, 1, 1),
            new Row("sound", effects::size,                                       1, 2, 1, 0, 0, 1),
            new Row("model", () -> ModelApi.attachments().size(),                 1, 2, 1, 0, 1, 1));
    }

    private static int index(Object[] entries, Object value) {
        for (int i = 0; i < entries.length; i++) if (entries[i] == value) return i;
        throw new AssertionError("Unexpected value " + value);
    }

    private static int label(Component value) { return value == null ? 0 : Integer.parseInt(value.getString()); }

    private int bar() {
        var e = mc.gui.hud.getBossOverlay().luancher$events().get(UUID.fromString(barId));
        return e == null ? 0 : label(e.getName());
    }

    private static Objective sidebar() { return mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR); }

    private static void serverSidebar(String value) {
        var b = mc.level.getScoreboard();
        b.setDisplayObjective(DisplaySlot.SIDEBAR,
            b.addObjective("server" + value, null, Component.literal(value), null, false, null));
    }

    private LocalChangeChecks(ModelMesh mesh) throws Exception {
        this.mesh = mesh;
        effects = ResourceChecks.map(LocalEffects.class, "EFFECTS");
        serverSidebar("0");
        mc.gui.hud.setTitle(Component.literal("0"));
    }

    private void write(LuaScript sc, int id) throws Exception {
        WorldEdits.ghostBlock(sc, BlockPos.ZERO, blocks[id]);
        EntityData.glow(sc, 7, target, true);
        EntityData.glowColor(sc, 7, id);
        call(sc, "hitboxSet", 7, id, id, id);
        call(sc, "hitboxShow", 7, id);
        call(sc, "hitboxOffset", 7, id, 0, 0);
        call(sc, "hitboxStyle", 7, "width", id);
        call(sc, "xraySet", id == 1, "", 0.5);
        Ghost.showItem(sc, mc.player, 0, new ItemStack(id));
        Ghost.setName(sc, "" + id);
        Ghost.setMode(sc, modes[id]);
        Controls.setRotation(sc, id, id, 0);
        call(sc, "camZoom", id + 1);
        call(sc, "camFreecam", true, id);
        call(sc, "camFreecamPos", id, 0, 0);
        call(sc, "titleShow", "" + id, "sub", 1, 30, 2);
        call(sc, "hudVisible", "title", id != 1);
        call(sc, "sidebarSet", "" + id, "");
        if (id == 1) barId = (String) call(sc, "bossBarAdd", "1", 0.3, "red", "progress")[0];
        else call(sc, "bossBarSet", barId, "Name", "2");
        call(sc, "notify", "example", "last", 30, 1);
        var sound = SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace("test"));
        LocalEffects.playUi(sc, new LocalEffects.FollowingSound(sound, new Entity(), 1, 1, false));
        var model = new ModelApi.Asset(sc, mesh);
        ResourceChecks.map(ModelApi.class, "MODELS").put(id, model);
        ResourceChecks.map(ModelApi.class, "ATTACHED").put(id,
            new ModelApi.Attachment(model, target, ModelApi.Part.Head, ModelApi.Options.DEFAULT));
    }

    private void update(boolean world) {
        if (world) {
            mc.level = new ClientLevel();
            mc.player = new LocalPlayer();
            mc.player.uuid = target;
            mc.gameMode = new MultiPlayerGameMode();
            ScriptManager.levelChanged(mc.level);
        } else {
            EntityData.unloaded(7);
            mc.gui.hud.setTitle(Component.literal("3"));
            var bars = mc.gui.hud.getBossOverlay().luancher$events();
            var id = UUID.fromString(barId);
            var old = bars.get(id);
            bars.put(id, new net.minecraft.client.gui.components.LerpingBossEvent(id, Component.literal("3"),
                1, old.getColor(), old.getOverlay(), false, false, false));
        }
        serverSidebar("3");
        mc.level.state = blocks[3];
        mc.level.time = 3;
        mc.level.rain = true;
        mc.player.getInventory().setItem(0, new ItemStack(3));
        mc.player.setYRot(3);
        mc.gameMode.setLocalMode(modes[3]);
    }

    private static void fail(LuaScript sc) {
        for (int i = 0; i < 10 && sc.isRunning(); i++) sc.tick();
        check(sc.status() == LuaScript.Status.ERROR, "expected error in second execution");
    }

    private static void disconnect(Path file) throws Exception {
        var a = start(file, "");
        var b = start(file, "error('new scoreboard')");
        call(a, "sidebarSet", "1", "row\n".repeat(25));
        var scores = mc.level.getScoreboard().scores;
        check(scores.size() == 15 && scores.getFirst() == 26 && scores.getLast() == 12, "sidebar score limit");
        call(a, "titleShow", "1", "", 0, 100, 0);
        call(a, "bossBarAdd", "1", 0.3, "red", "progress");
        a.finish();
        call(b, "sidebarClear");
        mc.level = new ClientLevel();
        ScriptManager.levelChanged(mc.level);
        fail(b);
        check(sidebar() == null, "rollback restored sidebar from a different scoreboard");
        ScriptManager.levelChanged(null);
        check(mc.gui.hud.luancher$title() == null && mc.gui.hud.getBossOverlay().luancher$events().isEmpty(),
            "old HUD survived disconnect");
        HudApi.resetGame();
    }

    private static void potions(Path file) throws Exception {
        var type = net.minecraft.world.effect.MobEffects.NIGHT_VISION;
        var p = mc.player;
        var a = start(file, "");
        var b = start(file, "error('effect')");
        p.addEffect(new net.minecraft.world.effect.MobEffectInstance(type, 200, 1, true, true, true));
        call(a, "fullbright", true);
        ClientPotions.tick(p);
        call(a, "fullbright", false);
        check(p.getEffect(type).getDuration() == 200, "fullbright replaced a server effect");
        var original = p.getEffect(type);
        ClientPotions.set(a, p, type, new net.minecraft.world.effect.MobEffectInstance(type, 400, 2, false, false, true));
        check(p.getEffect(type) == original && original.getAmplifier() == 2, "local effect did not merge");
        a.finish();
        ClientPotions.set(b, p, type, null);
        p.tickCount += 20;
        fail(b);
        check(p.getEffect(type).getDuration() == 380, "failed removal restarted an effect");
        ScriptManager.clear();
        check(p.getEffect(type).getDuration() == 180 && p.getEffect(type).isAmbient(), "server effect lifetime");
        var c = start(file, "");
        ClientPotions.set(c, p, type, null);
        call(c, "fullbright", true);
        c.finish();
        ClientPotions.tick(p);
        check(p.getEffect(type).getDuration() == 1200, "finished fullbright");
        var server = new net.minecraft.world.effect.MobEffectInstance(type, 40, 4, false, false, true);
        p.forceAddEffect(server, null); // ClientPacketListener.handleUpdateMobEffect
        ScriptManager.clear();
        check(p.getEffect(type) == server, "fresh effect overwritten");
    }

    private static void reversals(Path file) throws Exception {
        var a = start(file, "");
        var b = start(file, "error('undo resets')");
        var e = new Entity();
        int id = WorldEdits.ghostEntity(a, e);
        var pos = BlockPos.ZERO;
        var base = mc.level.state;
        var other = new BlockPos(-1, 0, -1);
        WorldEdits.delete(a, pos);
        WorldEdits.setTransparency(a, other, 0.5);
        WorldEdits.highlight(a, WorldEdits.BLOCK_HIGHLIGHTS, 0L, 123);
        EntityData.glow(a, id, e.getUUID(), true);
        Controls.setRotation(a, 45, 0, 1);
        call(a, "camNoBob", true);
        call(a, "camDistance", 9, true);
        call(a, "camNoHurt", true);
        call(a, "camFreelook", true);
        call(a, "hitboxShow", 11, 77);
        String bar = (String) call(a, "bossBarAdd", "1", 0.3, "red", "progress")[0];
        call(a, "titleShow", "1", "", 0, 3, 0);
        call(a, "sidebarSet", "1", "");
        a.finish();
        Controls.frame();
        float yaw = mc.player.getYRot();
        check(WorldEdits.undelete(b, pos), "undelete earlier script");
        call(b, "clearHighlights");
        call(b, "blockResetAllTransparency");
        call(b, "camDistance", 1, false);
        call(b, "camNoHurt", false);
        call(b, "camFreelook", false);
        call(b, "hitboxReset", 11);
        Controls.setRotation(b, 15, 25, 0);
        EntityData.glow(b, id, e.getUUID(), false);
        call(b, "ghostEntityMove", id, 42, 64, 1);
        check(e.x == 42 && !EntityData.GLOWING.containsKey(id), "move or disable glow");
        call(b, "ghostEntityRemove", id);
        WorldEdits.unloaded(e);
        call(b, "titleClear");
        call(b, "sidebarClear");
        call(b, "bossBarRemove", bar);
        check(mc.level.getEntity(id) == null && sidebar() == null && mc.gui.hud.luancher$title() == null
            && mc.gui.hud.getBossOverlay().luancher$events().isEmpty(), "local removals");
        mc.gui.hud.ticks += 4;
        fail(b);
        check(mc.level.state.isAir() && WorldEdits.deleted(pos), "undo UnDelete");
        check(WorldEdits.transparency(other) == 0.5 && WorldEdits.BLOCK_HIGHLIGHTS.get(0L).lastEntry().getValue() == 123,
            "undo reset transparency and highlights");
        check(CameraMods.noBob && CameraMods.noHurtCam && CameraMods.freelook && CameraMods.clip && CameraMods.distance == 9,
            "camera settings");
        check(Controls.cameraMoving() && mc.player.getYRot() == yaw, "previous animation");
        Controls.frame();
        check(mc.player.getYRot() > yaw, "resumed smooth turn");
        var cancel = start(file, "error('cancel')");
        Controls.cancelCamera(cancel);
        check(!Controls.cameraMoving(), "explicit cancel");
        fail(cancel);
        check(Controls.cameraMoving(), "failed cancel lost another execution's movement");
        check(Hitboxes.VISIBLE.get(11) == 77, "hitbox reset");
        check(mc.level.getEntity(id) == e && !e.removed && e.x == 0, "restore hidden entity and position");
        check(EntityData.GLOWING.get(id).equals(e.uuid), "undo glow off");
        check(label(sidebar().getDisplayName()) == 1 && mc.gui.hud.getBossOverlay().luancher$events().size() == 1
            && mc.gui.hud.luancher$title() == null, "HUD rollback must not restart an expired title");
        ScriptManager.clear();
        check(mc.level.state == base && mc.level.getEntity(id) == null && sidebar() == null, "Clear after undone reset");
        var aim = start(file, "");
        float initial = mc.player.getYRot();
        SilentLook.start(aim, 0, 60, 10, 0, -1, 0, 0);
        aim.finish();
        SilentLook.tick(mc);
        check(SilentLook.active() && mc.player.getYRot() == 60, "one-shot silent look");
        var interruption = start(file, "error('camera')");
        SilentLook.start(interruption, 0, 80, 10, 0, -1, 0, 0);
        fail(interruption);
        check(SilentLook.active() && mc.player.getYRot() == 60, "silent look rollback");
        ScriptManager.clear();
        check(!SilentLook.active() && mc.player.getYRot() == initial, "silent look Clear");
        var level = start(file, "");
        SilentLook.start(level, 0, 50, 0, 0, -1, 0, 0);
        mc.player = new LocalPlayer();
        mc.player.setYRot(77);
        ScriptManager.levelChanged(mc.level);
        level.kill(null);
        check(!SilentLook.active() && mc.player.getYRot() == 77, "silent look wrote into a new player");
        var c = start(file, "");
        WorldEdits.delete(c, pos);
        var air = mc.level.state;
        WorldEdits.serverBlock(new ClientLevel(), pos);
        check(WorldEdits.deleted(pos), "foreign block update");
        WorldEdits.serverBlock(mc.level, pos);
        check(!WorldEdits.deleted(pos), "identical server update");
        var server = new BlockState(false);
        WorldEdits.ghostBlock(c, other, server);
        WorldEdits.forgetChunk(0, 0);
        WorldEdits.forgetChunk(-1, -1);
        c.kill(null);
        ScriptManager.clear();
        check(mc.level.getBlockState(other) == server && mc.level.state == air, "unloaded chunk history");
    }

    static void run(Path file) throws Exception {
        Path obj = Files.createTempFile(Path.of("."), "matrix-", ".obj");
        ModelMesh mesh;
        try {
            Files.writeString(obj, "v 0 0 0\nv 0 1 0\nv 1 0 0\nf 1 2 3\n");
            mesh = ModelMesh.load(obj.toAbsolutePath().normalize().getParent(), obj.getFileName().toString());
        } finally { Files.deleteIfExists(obj); }
        for (String exit : List.of("clear", "world", "server")) {
            mc.level = new ClientLevel();
            mc.gameMode = new MultiPlayerGameMode();
            mc.player = new LocalPlayer();
            mc.gui.hud = new Hud();
            var fixture = new LocalChangeChecks(mesh);
            var table = fixture.matrix();
            var first = start(file, "");
            var second = start(file, "error('matrix rollback')");
            fixture.write(first, 1);
            first.finish();
            table.forEach(row -> row.verify("finish", row.finish));
            mc.gui.hud.ticks += 5;
            fixture.write(second, 2);
            table.forEach(row -> row.verify("two writers", row.two));
            if (!exit.equals("clear")) fixture.update(exit.equals("world"));
            fail(second);
            if (exit.equals("clear")) {
                table.forEach(row -> row.verify("error", row.error));
                check(mc.gui.hud.luancher$titleTime() == 28, "title restarted");
                check(Hitboxes.SIZES.get(7).x() == 1 && Hitboxes.OFFSETS.get(7).x() == 1
                    && Hitboxes.STYLES.get(7).width == 1, "hitbox layers");
            } else {
                table.forEach(row -> row.verify(exit, exit.equals("world") ? row.world : row.server));
                check(ModelApi.attachments().iterator().next().uuid().equals(fixture.target), "model UUID");
                var reader = start(file, "");
                var player = mc.player;
                mc.player = null;
                try {
                    var info = (Map<?, ?>) call(reader, "worldInfo")[0];
                    check(info.get("time").equals(3d) && info.get("raining").equals(true), "server clock/weather");
                } finally { mc.player = player; reader.finish(); }
            }
            ScriptManager.clear();
            if (exit.equals("clear")) {
                table.forEach(row -> row.verify("Clear", row.clear));
                check(mc.gui.hud.luancher$titleTime() == 95, "server title duration");
            } else {
                for (Row row : table) {
                    int value = exit.equals("world") ? row.world : row.server;
                    row.verify("Clear after " + exit, value == 3 ? 3 : row.clear);
                }
            }
        }
        mc.level = new ClientLevel();
        mc.player = new LocalPlayer();
        mc.gameMode = new MultiPlayerGameMode();
        mc.gui.hud = new Hud();
        disconnect(file);
        potions(file);
        reversals(file);
        System.out.println("Local change matrix passed: 19 rows, finish, second writer, error, Clear, dimension and server");
    }
}
