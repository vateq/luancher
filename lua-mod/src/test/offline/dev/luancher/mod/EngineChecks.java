package dev.luancher.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;

/** Exercises the data and queue boundaries without constructing a Minecraft client or initializing a world. */
public final class EngineChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        ModelImporterChecks.main(args);
        SkinningChecks.run();
        StorageChecks.run();
        ScriptFileChecks.run();
        coordinates();
        collisions();
        traces();
        glow();
        dataAndMenus();
        viewport();
        LayoutChecks.run();
        LuaUiChecks.run();
        System.out.println("Engine checks passed: " + checks);
    }

    private static void coordinates() {
        check(WorldData.coordinate(-0.2) == -1, "negative coordinate");
        check((WorldData.coordinate(-16.1) >> 4) == -2, "negative chunk");
        check(WorldData.coordinate(29_999_999.9) == 29_999_999, "upper bound");
        for (double d : new double[]{Double.POSITIVE_INFINITY, Double.NaN, 30_000_000, -30_000_001})
            reject(() -> WorldData.coordinate(d));
        String id = "560d7cf1-e532-46b2-a66c-a0185c1e7579";
        check(WorldData.uuid(id.toUpperCase(java.util.Locale.ROOT)).equals(UUID.fromString(id)), "UUID case");
        reject(() -> WorldData.uuid("1-2-3-4-5"));
        reject(() -> WorldData.uuid(id.replace("d", "g")));
        BlockPos pos = new BlockPos(-17, 91, 24);
        check(!WorldData.available(null, pos) && WorldData.chunk(null, 0, 0) == null, "outside a world");
        var stair = Shapes.or(Shapes.box(0, 0, 0, 1, 0.5, 1), Shapes.box(0, 0.5, 0, 0.5, 1, 1));
        var boxes = WorldData.boxes(stair, pos);
        check(boxes.size() == 2, "stair boxes");
        check(WorldData.boxes(Shapes.empty(), pos).isEmpty(), "empty shape");
        Map<?, ?> full = (Map<?, ?>) WorldData.boxes(Shapes.block(), pos).getFirst();
        check(full.get("MinX").equals(-17d) && full.get("MaxY").equals(92d) && full.get("MaxZ").equals(25d), "absolute boxes");
        var hit = Items.blockHit(pos, "Top", 0.1, 0.5, 0.75);
        check(hit.getBlockPos().equals(pos) && hit.getDirection() == Direction.UP, "face and block");
        check(hit.getLocation().equals(new Vec3(-16.9, 91.5, 24.75)), "local slab position");
        reject(() -> Items.blockHit(pos, "bad face", 0, 0, 0));
        reject(() -> Items.blockHit(pos, "up", 0, 2, 0));
        reject(() -> Items.blockHit(pos, "up", Double.NaN, 1, 0));
    }

    private static void collisions() {
        var box = WorldData.area(0, 1.5, 0, 1, 3, 1);
        var down = WorldData.sweep(box, Direction.Axis.Y, -2);
        check(down.minY == -0.5 && down.maxY == 3 && down.minX == 0, "downward sweep");
        check(WorldData.sweep(box, Direction.Axis.X, 16).maxX == 17, "positive X sweep");
        check(WorldData.sweep(box, Direction.Axis.Z, -1).minZ == -1, "negative Z sweep");
        check(Shapes.collide(Direction.Axis.Y, box, java.util.List.of(Shapes.block()), -2) == -0.5, "limited displacement");
        check(Shapes.collide(Direction.Axis.Y, box, java.util.List.of(Shapes.block()), 2) == 2, "motion away");
        reject(() -> WorldData.area(0, 0, 0, 8.1, 1, 1));
        reject(() -> WorldData.area(1, 1, 1, 1, 2, 2));
        reject(() -> WorldData.area(1, 1, 1, 0, 2, 2));
        reject(() -> WorldData.sweep(box, Direction.Axis.Y, -16.01));
        reject(() -> WorldData.sweep(box, Direction.Axis.X, Double.NaN));
    }

    private static void dataAndMenus() {
        check(RegistryData.identifier("stone").toString().equals("minecraft:stone"), "default registry namespace");
        check(RegistryData.identifier("mod:bear").getPath().equals("bear"), "custom registry ID");
        reject(() -> RegistryData.identifier(""));
        reject(() -> RegistryData.identifier("minecraft:"));
        reject(() -> RegistryData.identifier("Bad ID"));
        check(BlockEntityApi.pageIndex(1, 4) == 0 && BlockEntityApi.pageIndex(4, 4) == 3, "lectern pages");
        check(WorkstationApi.choice(1, 3) == 0 && WorkstationApi.choice(3, 3) == 2, "menu choices");
        for (double d : new double[]{0, 4, 1.5, Double.NaN, Double.POSITIVE_INFINITY}) {
            reject(() -> BlockEntityApi.pageIndex(d, 3));
            reject(() -> WorkstationApi.choice(d, 3));
        }
        reject(() -> WorkstationApi.choice(1, 0));
        reject(() -> BlockEntityApi.pageIndex(1, 0));
        BlockEntityApi.validateLine("a".repeat(384));
        BlockEntityApi.validateLine("");
        WorkstationApi.validateName("");
        for (String s : new String[]{"x".repeat(385), "x\ny", "a\u00a7bb", "\u007f"}) {
            reject(() -> WorkstationApi.validateName(s));
            reject(() -> BlockEntityApi.validateLine(s));
        }
        check(LocalEffects.bounded(2, 6, 0.5, 2) == 2, "pitch endpoint");
        for (double d : new double[]{Double.NaN, -1, 2.01, Double.POSITIVE_INFINITY})
            reject(() -> LocalEffects.bounded(d, 6, 0.5, 2));
        LocalEffects.tick();
        LocalEffects.release(null);
    }

    private static void viewport() {
        var m = new org.joml.Matrix4f().perspective((float) Math.PI / 2, 2f, 0.1f, 200);
        var center = ClientViewApi.unproject(m, 100, 50, 200, 100);
        check(center.distance(0, 0, -1) < 1E-5, "center ray");
        var corner = ClientViewApi.unproject(m, 0, 0, 200, 100);
        check(corner.distance(new org.joml.Vector3f(-2, 1, -1).normalize()) < 1E-5, "corner ray with aspect");
        var rotated = m.rotateY((float) Math.PI / 2);
        check(ClientViewApi.unproject(rotated, 100, 50, 200, 100).distance(1, 0, 0) < 1E-5, "view rotation");
        check(ClientViewApi.matrix(m).size() == 16 && ClientViewApi.matrix(m).get(2) == m.m02(), "column major");
        check(ClientViewApi.unproject(m, 10, 10, 0, 0) == null, "minimized");
        check(ClientViewApi.unproject(new org.joml.Matrix4f().zero(), 0, 0, 10, 10) == null, "singular");
        reject(() -> ClientViewApi.unproject(m, Double.NaN, 0, 100, 100));
        check(ClientViewApi.wrapWidth(120.9) == 120, "text pixels");
        reject(() -> ClientViewApi.wrapWidth(0));
        reject(() -> ClientViewApi.wrapWidth(Double.POSITIVE_INFINITY));
        check(UiApi.canvasHeight(0) == 0 && UiApi.canvasHeight(100000000) == 100000000, "virtual and automatic height");
        reject(() -> UiApi.canvasHeight(-1));
        reject(() -> UiApi.canvasHeight(Double.NaN));
        check(UiApi.clampScroll(500, 300, 100) == 200, "list shrank");
        check(UiApi.clampScroll(50, 10, 100) == 0, "no overflow");
        check(UiApi.clampScroll(36, 1000, 100) == 36, "valid scroll");
    }

    private static void glow() {
        UUID uuid = new UUID(0, 7);
        var first = new LuaScript("first", null, false);
        var second = new LuaScript("second", null, false);
        EntityData.glow(first, -3, uuid, true);
        EntityData.glowColor(first, -3, 123);
        EntityData.glow(second, -3, uuid, true);
        EntityData.glowColor(second, -3, 456);
        check(Combat.GLOW_COLORS.get(-3) == 456, "newest glow visible");
        EntityData.releaseGlow(second);
        check(Combat.GLOW_COLORS.get(-3) == 123 && !EntityData.ownsGlow(second), "restore earlier owner");
        EntityData.glow(second, -3, uuid, true);
        EntityData.releaseGlow(first);
        check(EntityData.ownsGlow(second) && !Combat.GLOW_COLORS.containsKey(-3), "removing older owner preserves overlay");
        check(Combat.matchesGlow(-3, uuid), "client glow");
        check(!Combat.matchesGlow(-3, new UUID(0, 8)), "reused entity ID");
        check(!Combat.matchesGlow(7, uuid), "different runtime ID");
        EntityData.glowColor(second, -3, 123);
        Combat.GLOW_COLORS.put(7, 42);
        EntityData.unloaded(-3);
        check(!EntityData.GLOWING.containsKey(-3) && !Combat.GLOW_COLORS.containsKey(-3), "unloaded glow");
        check(Combat.GLOW_COLORS.get(7) == 42, "keep other colors");
        check(!EntityData.ownsGlow(second), "unloading forgets owners");
        EntityData.forget();
        check(Combat.GLOW_COLORS.isEmpty(), "forget level colors");
    }

    private static void traces() {
        var from = new Vec3(0, 0.5, 0.5);
        var left = new Vec3(-3, 0.5, 0.5);
        var right = new Vec3(3, 0.5, 0.5);
        var previous = new BlockPos(-1, 0, 0);
        check(WorldTrace.entryPoint(from, right, previous) == null, "cell behind origin");
        check(WorldTrace.entryPoint(from, left, previous).equals(from), "negative boundary");
        check(WorldTrace.entryPoint(left, right, previous).equals(new Vec3(-1, 0.5, 0.5)), "unknown terrain");
        check(WorldTrace.entryPoint(right, left, previous).equals(from), "reverse segment");
        check(WorldTrace.entryPoint(from, right, new BlockPos(2, 0, 1)) == null, "parallel miss");
        check(WorldTrace.entryPoint(from, right, new BlockPos(3, 0, 0)) == null, "touch at endpoint");
        check(WorldTrace.entryPoint(Vec3.ZERO, new Vec3(2, 2, 0), new BlockPos(1, 0, 0)) == null, "corner graze");
        check(WorldTrace.endpoint(from, new Vec3(256, 0, 0)).x == 256, "length limit");
        reject(() -> WorldTrace.endpoint(from, Vec3.ZERO));
        reject(() -> WorldTrace.endpoint(from, new Vec3(256, 1, 0)));
        reject(() -> WorldTrace.endpoint(new Vec3(Double.NaN, 1, 0), right));
        reject(() -> WorldTrace.shape("bad"));
        reject(() -> WorldTrace.fluid("bad"));
    }

    static void subscriptions() throws Exception {
        int initial = checks;
        var a = new LuaScript("owner", null, false);
        var b = new LuaScript("other", null, false);
        WorldEvents.listen(a, "worldChunk", true);
        WorldEvents.listen(a, "worldChunk", false);
        reject(() -> WorldEvents.listen(a, "anything", true));
        int id = WorldEvents.watch(a, BlockPos.ZERO, null);
        for (int i = 1; i < 64; i++) WorldEvents.watch(a, new BlockPos(i, 1, 2), null);
        WorldEvents.unwatch(b, id);
        reject(() -> WorldEvents.watch(a, BlockPos.ZERO, null));
        WorldEvents.unwatch(a, id);
        WorldEvents.unwatch(a, id);
        WorldEvents.watch(a, BlockPos.ZERO, null);
        WorldEvents.tick(null);
        WorldEvents.levelChanged(null);
        WorldEvents.release(a);
        check(WorldEvents.watch(a, BlockPos.ZERO, null) != id, "release and reuse");
        WorldEvents.release(a);

        // Only the queue needs a running execution. Never open Lua or invoke game natives.
        a.queue("idle");
        var status = LuaScript.class.getDeclaredField("status");
        status.setAccessible(true);
        status.set(a, LuaScript.Status.RUNNING);
        check(!ScriptManager.watching(LuaScript.Signal.target), "no scripts, no target scan");
        for (var signal : LuaScript.Signal.values()) {
            check(a.listening(signal) && !b.listening(signal), "legacy running signals");
            a.signal(signal, false);
            check(!a.listening(signal), "disabled signal");
            a.signal(LuaScript.Signal.parse(signal.name()), true);
            check(a.listening(signal), "reactivated signal");
        }
        reject(() -> LuaScript.Signal.parse("bad"));
        var frames = LuaScript.class.getDeclaredField("events");
        frames.setAccessible(true);
        var received = (ArrayDeque<?>) frames.get(a);
        ClientViewApi.frame(0);
        ClientViewApi.tick();
        check(received.isEmpty(), "idle HUD");
        ClientViewApi.listen(a, true);
        for (int i = 0; i < 999; i++) ClientViewApi.frame(0.25f);
        ClientViewApi.frame(0.75f);
        ClientViewApi.tick();
        ClientViewApi.tick();
        check(received.size() == 1, "coalesced HUD frames");
        Object[] entry = (Object[]) received.remove();
        check(entry[0].equals("hudframes") && entry[1].equals(1000L) && entry[2].equals(0.75f), "HUD payload");
        ClientViewApi.listen(a, false);
        ClientViewApi.frame(0);
        ClientViewApi.tick();
        check(received.isEmpty(), "unsubscribe HUD");
        ClientViewApi.listen(a, true);
        check(!ParticleEvents.active(), "no idle particle observation");
        ParticleEvents.listen(a, true);
        var type = RegistryData.identifier("flame");
        for (int i = 0; i < 150; i++) ParticleEvents.enqueue(type, i, 0, 0, 1, 0, 0);
        ParticleEvents.tick();
        ParticleEvents.tick();
        entry = (Object[]) received.remove();
        check(received.isEmpty() && entry[0].equals("localparticles") && entry[2].equals(22L), "particle overflow");
        var data = (java.util.List<?>) entry[1];
        check(data.size() == 128 && ((Map<?, ?>) data.get(127)).get("X").equals(127d), "particle positions");
        ParticleEvents.enqueue(type, 0, 0, 0, 0, 0, 0);
        ParticleEvents.listen(a, false);
        ParticleEvents.tick();
        check(received.isEmpty() && !ParticleEvents.active(), "discard pending particles");
        ParticleEvents.listen(a, true);
        int before = LuaLog.version();
        for (int i = 0; i < 512; i++) a.queue("event", i);
        check(a.eventsDropped() == 0 && LuaLog.version() == before, "queue capacity");
        for (int i = 0; i < 50; i++) a.queue("extra");
        check(a.eventsDropped() == 50 && b.eventsDropped() == 0, "overflow per execution");
        check(LuaLog.version() == before + 1, "one warning without recursion");
        var queue = received;
        check(queue.size() == 512 && ((Object[]) queue.getFirst())[1].equals(0), "FIFO preserved");
        queue.removeFirst();
        a.queue("new");
        a.queue("overflow");
        check(a.eventsDropped() == 51 && LuaLog.version() == before + 1, "warning stays quiet");
        for (int i = 0; i < 64; i++) WorldEvents.watch(a, BlockPos.ZERO, null);
        Controls.setNoMissDelay(a, true);
        Controls.setNoMissDelay(b, true);
        status.set(b, LuaScript.Status.RUNNING);
        b.kill(null);
        check(!Controls.noMissDelay(), "Clear releases controls");
        Controls.setNoMissDelay(a, true);
        a.finish();
        check(Controls.noMissDelay(), "a normal end keeps controls");
        Controls.setNoMissDelay(a, false);
        check(!ParticleEvents.active(), "finish removes particle subscription");
        check(queue.isEmpty() && !a.isRunning(), "finish clears queue");
        check(WorldEvents.watch(a, BlockPos.ZERO, null) != id, "finish removes watches");
        WorldEvents.release(a);
        System.out.println("Queue and subscription checks passed: " + (checks - initial));
    }

    private static void reject(Runnable fn) {
        try {
            fn.run();
            throw new AssertionError("Expected validation failure");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage() != null && !expected.getMessage().isBlank(), "error detail");
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
