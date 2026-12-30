package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.lang.reflect.Field;
import java.util.Map;

/** NoFall against the fall rules of the 26.3 server: count the way down, hurt on "on ground", clear on a step up. */
final class NoFallChecks {
    private static final class FakePlayer extends LocalPlayer {
        boolean gliding;
        FakePlayer() { super(null, null, null, null, null, null, false, null, null); }
        @Override public boolean isDeadOrDying() { return false; }
        @Override public boolean isFallFlying() { return gliding; }
    }

    private static final class Server {
        double y, fallen;
        int damage;
        void move(double to, boolean ground) {
            double dy = to - y;
            if (dy < 0) fallen -= (float) dy;
            if (ground) {
                damage += Math.max(0, (int) Math.floor(fallen + 1e-6 - 3));
                fallen = 0;
            }
            if (dy > 0) fallen = 0;
            y = to;
        }
    }

    /** Each step consumes a whole client frame, including a step up during a fall. */
    private static void tick(NoFall client, Server server, double y, boolean ground, boolean active) {
        if (active && client.needsStepUp(y)) {
            y = client.y() + 1e-6;
            ground = false;
        } else if (active) y = client.limitDrop(y);
        server.move(y, client.sent(0, y, 0, ground, active) || ground);
    }

    static void run() throws Exception {
        int unprotected = 0;
        for (double height = 0.5; height <= 300; height += 0.37) {
            // Turned on before the fall, and at several points in the middle of it.
            for (int from : new int[] {0, 5, 12, 20, 40, Integer.MAX_VALUE}) {
                var client = new NoFall();
                var server = new Server();
                double y = server.y = height, v = 0;
                tick(client, server, y, true, from == 0);
                for (int i = 1; y > 0; i++) {
                    v = (v - 0.08) * 0.98;
                    y = Math.max(0, y + v);
                    tick(client, server, y, y == 0, i >= from);
                }
                if (from == 0) PacketChecks.check(server.damage == 0, "fall from " + height + " dealt " + server.damage);
                else if (from == Integer.MAX_VALUE) unprotected += server.damage;
                else if (height > 100) PacketChecks.check(server.damage == 0, "turned on at tick " + from + " from " + height + " dealt " + server.damage);
            }
        }
        PacketChecks.check(unprotected > 1000, "the server model deals no damage");

        // Flying down at every speed of the fly modes, from a standstill and with pauses.
        for (double speed = 0.1; speed <= 3.9; speed += 0.1) {
            var client = new NoFall();
            var server = new Server();
            double y = server.y = 1000;
            for (int i = 0; i < 200; i++) {
                if (i % 7 != 0) y -= i % 3 == 0 ? speed / 2 : speed;
                tick(client, server, y, false, true);
            }
            tick(client, server, y - speed, true, true);
            PacketChecks.check(server.damage == 0, "flying down at " + speed + " dealt " + server.damage);
        }

        // A teleport is not a fall and never sends a step from the old place.
        var moved = new NoFall();
        moved.sent(0, 200, 0, true, true);
        moved.sent(0, 198, 0, false, false);
        moved.teleported();
        PacketChecks.check(!moved.needsStepUp(10) && !moved.sent(5, 10, 5, false, true), "teleport counted as a fall");

        packets();
        System.out.println("PASS NoFall in falls, fly modes, teleports and when turned on in the air");
    }

    /** The same through the path the game uses. */
    private static void packets() throws Exception {
        Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var player = (FakePlayer) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(FakePlayer.class);
        Field instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object before = instance.get(null);
        if (before == null) instance.set(null, ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(Minecraft.class));
        var make = Class.forName("dev.luancher.mod.PlayerMods$Mod").getDeclaredConstructors()[0];
        make.setAccessible(true);
        Field mods = PlayerMods.class.getDeclaredField("MODS");
        mods.setAccessible(true);
        @SuppressWarnings("unchecked") var map = (Map<String, Object>) mods.get(null);
        Minecraft.getInstance().player = player;
        try {
            for (boolean on : new boolean[] {true, false}) {
                PacketHooks.resetMoves();
                if (on) map.put("noFall", make.newInstance(1, 1d));
                else map.remove("noFall");
                var server = new Server();
                double y = server.y = 120, v = 0;
                for (int i = 0; y > 0; i++) {
                    PacketHooks.beforeTick();
                    v = (v - 0.08) * 0.98;
                    y = Math.max(0, y + v);
                    var sent = (ServerboundMovePlayerPacket) PacketHooks.modifyOutgoing(i % 2 == 0
                        ? new ServerboundMovePlayerPacket.Pos(1, y, 2, y == 0, false)
                        : new ServerboundMovePlayerPacket.PosRot(1, y, 2, 30, 40, y == 0, false));
                    PacketChecks.check(sent.getY(-1) == y && sent.getX(-1) == 1 && sent.getZ(-1) == 2
                        && sent.hasRotation() == (i % 2 != 0), "NoFall changed more than the ground state");
                    server.move(y, sent.isOnGround());
                }
                PacketChecks.check(on == (server.damage == 0), "packet path with NoFall " + on + " dealt " + server.damage);
            }
        } finally {
            map.remove("noFall");
            Minecraft.getInstance().player = null;
            instance.set(null, before);
            PacketHooks.resetMoves();
        }
    }
}
