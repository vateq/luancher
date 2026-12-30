package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import party.iroiro.luajava.lua51.Lua51;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.HookNameChecks.*;
import static dev.luancher.mod.PacketChecks.*;

/** The real Lua dispatcher, movement pipeline and vanilla prediction buffer, without a socket or a client loop. */
final class VanillaChecks {
    private static final ServerboundAttackPacket HIT = new ServerboundAttackPacket(7);
    private static final ServerboundClientTickEndPacket END = ServerboundClientTickEndPacket.INSTANCE;
    private static final BlockPos BLOCK = new BlockPos(4, 65, 3);

    private static final class Player extends LocalPlayer {
        Player() { super(null, null, null, null, null, null, false, null, null); }
        Abilities abilities;
        boolean alive, grounded, sprint, blind;
        float charge;
        @Override public boolean isAlive() { return alive; }
        @Override public boolean isDeadOrDying() { return !alive; }
        @Override public boolean onGround() { return grounded; }
        @Override public boolean isSprinting() { return sprint; }
        @Override public boolean isMobilityRestricted() { return blind; }
        @Override public boolean isFallFlying() { return false; }
        @Override public boolean isInWater() { return false; }
        @Override public boolean isInLava() { return false; }
        @Override public boolean isPassenger() { return false; }
        @Override public boolean onClimbable() { return false; }
        @Override public Abilities getAbilities() { return abilities; }
        @Override public float getAttackStrengthScale(float delta) { return delta == .5f ? charge : 0; }
        void at(double x, double y) throws Exception { put(this, Entity.class, "position", new Vec3(x, y, 3)); }
    }

    private static final class Level extends ClientLevel {
        Level() { super(null, null, null, null, 0, 0, null, false, 0L, 0); }
        Player target;
        List<BlockPos> restored;
        @Override public Entity getEntity(int id) { return id == 7 ? target : null; }
        @Override public void syncBlockState(BlockPos pos, BlockState state, Vec3 playerPos) {
            check(state.is(Blocks.STONE), "wrong verified state");
            restored.add(pos);
        }
    }

    private static final class Link extends ClientPacketListener {
        Link() { super(null, null, null); }
        List<Packet<?>> wire;
        Connection conn;
        @Override public Connection getConnection() { return conn; }
        @Override public boolean isAcceptingMessages() { return true; }
        @Override public void send(Packet<?> p) {
            Packet<?> result = PacketHooks.onOutgoing(p);
            if (result != null) wire.add(result);
        }
        void boundary() { send(END); PacketHooks.afterTick(); PacketHooks.beforeTick(); }
    }

    // Consume a delayed batch in one server tick. Only a client tick marker frees a position slot.
    private static final class Server {
        boolean duplicate, sprint, ground = true, critical;
        int attacks, damage, actions, ack = -1;
        double x, y = 64, fall, hitX;
        float yaw;
        Server(Link link, boolean sprinting, float charge) {
            sprint = sprinting;
            boolean occupied = false;
            for (var p : link.wire) {
                if (p == END) occupied = false;
                if (p instanceof ServerboundPlayerCommandPacket command) {
                    switch (command.getAction()) {
                        case START_SPRINTING -> sprint = true;
                        case STOP_SPRINTING -> sprint = false;
                    }
                }
                if (p instanceof ServerboundMovePlayerPacket move) {
                    duplicate |= occupied && move.hasPosition();
                    occupied |= move.hasPosition();
                    yaw = move.getYRot(yaw);
                    x = move.getX(x);
                    double next = move.getY(y);
                    fall = next > y ? 0 : fall + (float)(y - next);
                    y = next;
                    ground = move.isOnGround();
                    if (ground) {
                        damage += Math.max(0, (int)Math.floor(fall - 3));
                        fall = 0;
                    }
                }
                if (p instanceof ServerboundPlayerActionPacket dig) {
                    switch (dig.getAction()) {
                        case START_DESTROY_BLOCK, STOP_DESTROY_BLOCK, ABORT_DESTROY_BLOCK -> {
                            // ackBlockChangesUpTo is cumulative within a server tick, not deduplication.
                            actions++;
                            check(dig.getSequence() >= 0, "negative prediction sequence");
                            ack = Math.max(ack, dig.getSequence());
                        }
                    }
                }
                if (p instanceof ServerboundAttackPacket attack) {
                    attacks++;
                    hitX = x;
                    critical = attack.entityId() == 7 && charge > .9f && !ground && fall > 0 && !sprint;
                    charge = 0;
                }
            }
        }
    }

    private final Lua51 lua;
    private final Link link;
    private final Level level;
    private final Player player;
    private final Map<String, Object> mods;
    private final Object enabled;
    private final List<String> failures = new ArrayList<>();
    private final BlockStatePredictionHandler predictions = new BlockStatePredictionHandler();

    @SuppressWarnings("unchecked")
    private VanillaChecks(Lua51 lua, Minecraft mc) throws Exception {
        this.lua = lua;
        var make = Class.forName("dev.luancher.mod.PlayerMods$Mod").getDeclaredConstructors()[0];
        make.setAccessible(true);
        enabled = make.newInstance(1, 1d);
        var map = PlayerMods.class.getDeclaredField("MODS");
        map.setAccessible(true);
        mods = (Map<String, Object>) map.get(null);
        link = empty(Link.class);
        link.wire = new ArrayList<>();
        link.conn = empty(Connection.class);
        put(link.conn, Connection.class, "packetListener", link);
        level = empty(Level.class);
        level.target = empty(Player.class);
        level.target.alive = true;
        level.restored = new ArrayList<>();
        put(level, ClientLevel.class, "blockStatePredictionHandler", predictions);
        player = empty(Player.class);
        put(player, Entity.class, "id", 1);
        put(level.target, Entity.class, "id", 7);
        put(player, LocalPlayer.class, "connection", link);
        mc.level = level;
        mc.player = player;
    }

    private void expect(boolean ok, String message) { if (!ok) failures.add(message); }

    private void reset() throws Exception {
        lua.run("hooks.UnhookAll()");
        PacketSpy.releaseHeld(owner);
        PacketHooks.resetMoves();
        PacketHooks.posThisTick = false;
        mods.remove("criticals");
        mods.remove("noFall");
        link.wire.clear();
        player.alive = player.grounded = true;
        player.sprint = player.blind = false;
        player.charge = 1;
        player.abilities = new Abilities();
        player.at(0, 64);
    }

    private static ServerboundMovePlayerPacket.Pos pos(double x, double y) {
        return new ServerboundMovePlayerPacket.Pos(x, y, 3, y == 64, false);
    }

    private void criticals() throws Exception {
        reset();
        mods.put("criticals", enabled);
        mods.put("noFall", enabled);
        player.sprint = true;
        link.send(HIT);
        player.charge = 0; // the local attack has already reset the ticker
        player.at(1, 64);
        link.send(pos(1, 64));
        link.boundary();
        player.at(2, 64);
        link.send(new ServerboundMovePlayerPacket.PosRot(2, 64, 3, 37, 10, true, false));
        link.boundary();
        link.boundary();
        var server = new Server(link, true, 1);
        expect(!server.duplicate && server.attacks == 1 && server.critical && server.sprint, "batched sprint hit");
        expect(server.hitX == 2 && server.yaw == 37 && server.x == 2 && server.y == 64, "stale crit position/rotation");

        for (String mode : List.of("cooldown", "flight", "fall", "blind", "unknown")) {
            reset();
            mods.put("criticals", enabled);
            player.charge = mode.equals("cooldown") ? .9f : 1;
            player.grounded = !mode.equals("fall");
            player.abilities.flying = mode.equals("flight");
            player.blind = mode.equals("blind");
            var packet = mode.equals("unknown") ? new ServerboundAttackPacket(10) : HIT;
            link.send(packet);
            expect(link.wire.equals(List.of(packet)), "delayed ordinary hit: " + mode);
        }
        reset();
        mods.put("criticals", enabled);
        player.sprint = true;
        link.send(HIT);
        link.boundary();
        player.abilities.flying = true;
        player.grounded = false;
        player.at(4, 67);
        link.send(pos(4, 67));
        link.boundary();
        server = new Server(link, true, 1);
        expect(server.attacks == 1 && server.x == 4 && server.y == 67 && !server.critical && server.sprint,
            "flight started during hit");

        reset();
        mods.put("criticals", enabled);
        mods.put("noFall", enabled);
        player.grounded = false;
        player.abilities.flying = true;
        player.at(2, 72);
        // Same Set used by Flight when hovering. Criticals must not add its own vertical steps.
        lua.run("hookfunction(Enum.Packet.Move_Player_Pos, function(p) p:Set('y', p:Get('y') - .0313) end)");
        link.send(HIT);
        link.send(pos(2, 72));
        link.boundary();
        lua.run("hooks.UnhookAll()");
        server = new Server(link, false, 1);
        expect(link.wire.getFirst() == HIT && !server.duplicate && server.attacks == 1
            && Math.abs(server.y - (72 - .0313)) < 1e-8, "flight movement edit lost to criticals or NoFall");

        reset();
        mods.put("criticals", enabled);
        link.send(HIT);
        link.boundary();
        PacketHooks.handleIncoming(new ClientboundSetHealthPacket(0, 3, 0), 0, 0);
        player.alive = false; // packet applied before the next Fabric tick
        link.send(pos(1, 64));
        link.boundary();
        expect(new Server(link, false, 1).attacks == 0, "queued attack escaped between death and beforeTick");
    }

    private void moves() throws Exception {
        reset();
        link.send(END);
        PacketHooks.sendMove(pos(0, 63.95), owner); // after ClientTickEnd, before Fabric START_CLIENT_TICK
        PacketHooks.beforeTick();
        player.at(1, 64);
        link.send(pos(1, 64));
        link.boundary();
        link.boundary();
        var server = new Server(link, false, 1);
        expect(!server.duplicate && server.x == 1, "two positions across local tick boundary or lost client move");

        reset();
        for (int y : new int[]{64, 62, 59, 57, 55}) {
            if (y == 57) mods.put("noFall", enabled);
            player.at(0, y);
            player.grounded = false;
            link.send(pos(0, y));
            link.boundary();
        }
        link.boundary(); // idle frame after the player catches up
        server = new Server(link, false, 1);
        expect(!server.duplicate && server.damage == 0 && server.y == 55, "late NoFall sent two positions");

        for (String change : List.of("teleport", "death", "world", "overtaken")) {
            reset();
            lua.run("hookfunction(Enum.Packet.Move_Player_Pos,function(p) waiting=p:Hold() end)");
            link.send(pos(0, 62));
            lua.run("hooks.UnhookAll()");
            link.send(pos(1, 64));
            if (!change.equals("overtaken")) PacketHooks.sendMove(pos(2, 64), owner);
            switch (change) {
                case "teleport" -> link.send(new ServerboundAcceptTeleportationPacket(3, 100, 88, 100, 0, 0));
                case "death" -> { player.alive = false; PacketHooks.beforeTick(); }
                case "world" -> PacketHooks.worldChanged();
            }
            lua.run("released=waiting:Send()");
            lua.getGlobal("released");
            boolean sent = lua.toBoolean(-1);
            lua.pop(1);
            expect(!sent && !PacketHooks.owns(owner), "stale held or queued position: " + change);
        }
    }

    private void falls() throws Exception {
        for (int enable : new int[]{0, 5, 15, 50, 80, 100}) {
            reset();
            double y = 340, v = 0;
            player.at(0, y);
            link.send(pos(0, y));
            link.boundary();
            for (int frame = 0; y > 64; frame++) {
                if (frame == enable) mods.put("noFall", enabled);
                v = (v - .08) * .98;
                y = Math.max(64, y + v);
                player.at(0, y);
                player.grounded = y == 64;
                link.send(pos(0, y));
                link.boundary();
            }
            link.boundary();
            link.boundary();
            var server = new Server(link, false, 1);
            expect(server.damage == 0 && !server.duplicate && server.ground && server.y == 64,
                "NoFall during fast descent at " + enable + " damage=" + server.damage + " y=" + server.y);
        }
    }

    private void decisions() throws Exception {
        reset();
        lua.run("hookfunction(Enum.Packet.Attack, function(p) p:Set('entityId', 9); p:Delay(0) end)");
        link.send(HIT);
        expect(link.wire.isEmpty(), "Delay forwarded the original");
        lua.run("dispatch('tick'); dispatch('tick'); hooks.UnhookAll()");
        expect(link.wire.size() == 1 && link.wire.getFirst() instanceof ServerboundAttackPacket hit
            && hit.entityId() == 9, "delayed attack did not preserve Set exactly once");

        reset();
        lua.run("hookfunction('container_click', function(p) p:Cancel() end)");
        link.send(click(3));
        expect(link.wire.isEmpty(), "cancelled inventory click reached server");
        lua.run("hooks.UnhookAll(); hookfunction('container_click', function(p) p:Set('slotNum', 5); clickHeld=p:Hold() end)");
        link.send(click(3));
        lua.run("assert(clickHeld:Send() and not clickHeld:Send()); hooks.UnhookAll()");
        expect(link.wire.size() == 1 && link.wire.getFirst() instanceof ServerboundContainerClickPacket c
            && c.slotNum() == 5, "held click did not preserve selection");

        reset();
        lua.run("hookfunction(Enum.Packet.Move_Player_Pos, function(p) delayed=p:Delay(0) end)");
        link.send(pos(2, 64));
        lua.run("hooks.UnhookAll()");
        link.send(new ServerboundAcceptTeleportationPacket(3, 100, 88, 100, 0, 0));
        lua.run("dispatch('tick'); dispatch('tick')");
        expect(link.wire.size() == 1, "delayed position crossed teleport");

        reset();
        long old = PacketSpy.keep(pos(1, 64), true, owner, 0, 0);
        link.send(new ServerboundAcceptTeleportationPacket(3, 100, 88, 100, 0, 0));
        lua.run("stale=bridge.spySend(" + old + ")");
        expect(link.wire.size() == 1, "Resend crossed teleport");

        reset();
        link.send(pos(0, 64));
        PacketHooks.sendMove(pos(1, 64), owner);
        link.boundary();
        player.at(3, 64);
        link.send(pos(3, 64));
        link.boundary();
        expect(new Server(link, false, 1).x == 3, "queued replay overwrote newer player movement");

        reset();
        mods.put("criticals", enabled);
        player.sprint = true;
        link.send(HIT);
        link.boundary();
        link.send(new ServerboundAcceptTeleportationPacket(4, 9, 70, 9, 0, 0));
        link.boundary();
        var interrupted = new Server(link, true, 1);
        expect(interrupted.attacks == 0 && interrupted.sprint, "critical crossed teleport or left sprint off");

        reset();
        lua.run("moves={}; hookfunction(Enum.Packet.Move_Player_Pos, function(p) moves[#moves+1]=p:Hold() end)");
        link.send(pos(1, 64));
        link.boundary();
        link.send(pos(2, 64));
        link.boundary();
        lua.run("hooks.UnhookAll(); moves[1]:Send(); moves[2]:Send()");
        link.boundary();
        link.boundary();
        var ordered = new Server(link, false, 1);
        expect(!ordered.duplicate && ordered.x == 2 && link.wire.stream().filter(PacketHooks::isPositionPacket).count() == 2,
            "a released move invalidated a newer held move");

        reset();
        mods.put("criticals", enabled);
        link.send(HIT);
        link.boundary();
        link.send(pos(1, 64));
        link.send(new ServerboundMovePlayerPacket.Rot(80, 20, true, false));
        link.boundary();
        var turned = new Server(link, false, 1);
        expect(turned.critical && turned.yaw == 80, "rotation cleared falling state before hit");

        reset();
        link.send(pos(1, 64));
        lua.run("hookfunction('client_tick_end', function(p) p:Cancel() end)");
        link.boundary();
        lua.run("hooks.UnhookAll()");
        player.at(2, 64);
        link.send(pos(2, 64));
        link.boundary();
        link.boundary();
        var lostMarker = new Server(link, false, 1);
        expect(!lostMarker.duplicate && lostMarker.x == 2, "cancelled marker freed position slot");
    }

    private void blocks() throws Exception {
        reset();
        var action = ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
        try (var first = predictions.startPredicting()) {
            first.retainKnownServerState(BLOCK.below(), Blocks.STONE.defaultBlockState(), player);
            link.send(new ServerboundPlayerActionPacket(action, BLOCK.below(), Direction.UP, first.currentSequence()));
        }
        lua.run("hookfunction(Enum.Packet.Player_Action, function(p) p:Cancel() end)");
        try (var second = predictions.startPredicting()) {
            second.retainKnownServerState(BLOCK, Blocks.STONE.defaultBlockState(), player);
            link.send(new ServerboundPlayerActionPacket(action, BLOCK, Direction.UP, second.currentSequence()));
        }
        link.boundary();
        expect(level.restored.equals(List.of(BLOCK)), "cancelled dig left a ghost or acknowledged previous dig");
        predictions.endPredictionsUpTo(1, level);
        expect(level.restored.equals(List.of(BLOCK, BLOCK.below())), "legitimate ACK was consumed");
        lua.run("hooks.UnhookAll(); hookfunction('use_item_on', function(p) heldBlock=p:Hold() end)");
        var hit = new BlockHitResult(Vec3.atCenterOf(BLOCK), Direction.UP, BLOCK, false);
        try (var p = predictions.startPredicting()) {
            p.retainKnownServerState(BLOCK.above(), Blocks.STONE.defaultBlockState(), player);
            link.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, p.currentSequence()));
        }
        link.boundary();
        expect(level.restored.contains(BLOCK.above()), "held placement left a ghost");
        int old = predictions.currentSequence();
        lua.run("assert(heldBlock:Send() and not heldBlock:Send()); hooks.UnhookAll()");
        expect(link.wire.getLast() instanceof ServerboundUseItemOnPacket use && use.sequence() > old
            && use.sequence() == predictions.currentSequence() && !predictions.isPredicting(), "held placement reused stale ACK");
        lua.run("hookfunction('use_item', function(p) p:Set('sequence', -1) end)");
        link.send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, old, 17, 22));
        expect(link.wire.getLast() instanceof ServerboundUseItemPacket item && item.sequence() == old,
            "Set overwrote the prediction sequence with a disconnecting value");
        lua.run("hooks.UnhookAll()");
        lua.run("hookfunction('use_item', function(p) p:Set('sequence', 0) end)");
        link.send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, old, 17, 22));
        expect(link.wire.getLast() instanceof ServerboundUseItemPacket item && item.sequence() == old,
            "Set removed the prediction sequence");
        lua.run("hooks.UnhookAll()");
        long replay = PacketSpy.keep(new ServerboundPlayerActionPacket(action, BLOCK, Direction.UP, 1), true, owner, 0, 0);
        lua.run("assert(bridge.spySend(" + replay + "))");
        expect(link.wire.getLast() instanceof ServerboundPlayerActionPacket dig && dig.getSequence() > old + 1
            && dig.getSequence() == predictions.currentSequence(), "replayed old dig sequence");

        // A server can process the same number twice. Neither old ACK can retire a newer prediction.
        link.wire.clear();
        try (var p = predictions.startPredicting()) {
            p.retainKnownServerState(BLOCK.east(), Blocks.STONE.defaultBlockState(), player);
        }
        var original = new ServerboundPlayerActionPacket(action, BLOCK, Direction.UP, 1);
        link.send(original);
        link.send(original);
        var server = new Server(link, false, 1);
        predictions.endPredictionsUpTo(server.ack, level);
        expect(server.actions == 2 && server.ack == 1 && !level.restored.contains(BLOCK.east()), "old ACK retired a new block");
        lua.run("assert(bridge.spySend(" + replay + "))");
        server = new Server(link, false, 1);
        predictions.endPredictionsUpTo(server.ack, level);
        expect(server.actions == 3 && level.restored.contains(BLOCK.east()), "new ACK left a ghost block");

        try (var p = predictions.startPredicting()) {
            int open = p.currentSequence();
            lua.run("assert(bridge.spySend(" + replay + "))");
            expect(p.isPredicting() && p.currentSequence() == open
                && link.wire.getLast() instanceof ServerboundPlayerActionPacket nested && nested.getSequence() == 0,
                "nested replay closed the active client prediction");
        }
    }

    private void costs() throws Exception {
        reset();
        var move = pos(4, 64);
        var status = new ServerboundMovePlayerPacket.StatusOnly(false, false);
        var slot = new ServerboundSetCarriedItemPacket(2);
        for (String filter : List.of("move_player_pos", "*")) {
            lua.run("nCalls=0; hookfunction('" + filter + "', function(p) nCalls=nCalls+1 end)");
            PacketCosts.stage("outgoing move (" + filter + ")", () -> {
                PacketHooks.posThisTick = false;
                check(PacketHooks.onOutgoing(move) == move, "movement observer changed position");
            });
            lua.run("assert(nCalls==20000, nCalls); hooks.UnhookAll()");
        }
        lua.run("nCalls=0; hookfunction('*', function(p) nCalls=nCalls+1 end)");
        for (int i = 0; i < 3; i++) {
            PacketCosts.stage("mixed burst (*), four packets", () -> {
                PacketHooks.posThisTick = false;
                check(PacketHooks.onOutgoing(move) == move && PacketHooks.onOutgoing(status) == status
                    && PacketHooks.onOutgoing(slot) == slot && PacketHooks.handleIncoming(CLOSE, 0, 0) == CLOSE,
                    "wildcard observer changed traffic");
            });
            lua.run("assert(nCalls==80000, nCalls); nCalls=0");
        }
        lua.run("hooks.UnhookAll()");
    }

    static void run(Lua51 lua) throws Exception {
        var instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        var before = instance.get(null);
        var mc = client();
        instance.set(null, mc);
        try {
            var tests = new VanillaChecks(lua, mc);
            try {
                tests.costs();
                tests.criticals();
                tests.moves();
                tests.falls();
                tests.decisions();
                tests.blocks();
                check(tests.failures.isEmpty(), "Vanilla 26.3: " + tests.failures);
            } finally { tests.reset(); }
        } finally { instance.set(null, before); }
        System.out.println("PASS delayed client ticks, charged attacks, queued movement, block predictions and ACKs");
    }
}
