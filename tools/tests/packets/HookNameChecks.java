package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.Entity;
import party.iroiro.luajava.lua51.Lua51;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Cancelling a hit and other actions through the path the game uses, by every accepted packet name. */
final class HookNameChecks {
    private static final ServerboundAttackPacket HIT = new ServerboundAttackPacket(7);

    static void put(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    static <T> T empty(Class<T> type) throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return type.cast(((sun.misc.Unsafe) f.get(null)).allocateInstance(type));
    }

    /** An empty client: only its identity and thread are used. Nothing is constructed or started. */
    static Minecraft client() throws Exception {
        var mc = empty(Minecraft.class);
        for (Field t : Minecraft.class.getDeclaredFields())
            if (t.getType() == Thread.class && !Modifier.isStatic(t.getModifiers())) { t.setAccessible(true); t.set(mc, Thread.currentThread()); }
        return mc;
    }

    private static void cancels(Lua51 lua, String filter, Packet<?> packet) {
        lua.run("hits=0; hooks.HookPacket(" + filter + ", function(p) hits=hits+1 return false end)");
        PacketChecks.check(PacketHooks.onOutgoing(packet) == null, filter + " did not cancel " + PacketHooks.name(packet));
        lua.run("assert(hits==1); hooks.UnhookAll()");
        PacketChecks.check(PacketHooks.onOutgoing(packet) == packet, "unhook " + filter);
    }

    static void run(Lua51 lua) throws Exception {
        Field instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object before = instance.get(null);
        instance.set(null, client());
        try {
            PacketChecks.check(Minecraft.getInstance().isSameThread(), "client stand-in");
            for (String name : List.of("'attack'", "'Attack'", "'minecraft:attack'", "'ServerboundAttackPacket'", "Enum.Packet.Attack"))
                cancels(lua, name, HIT);
            cancels(lua, "'punch'", ServerboundPunchPacket.INSTANCE);
            cancels(lua, "Enum.Packet.Set_Carried_Item", new ServerboundSetCarriedItemPacket(2));
            cancels(lua, "'chat_command'", new ServerboundChatCommandPacket("home"));
            lua.run("hooks.HookPacket('punch', function() return false end, 'out')");
            PacketChecks.check(PacketHooks.onOutgoing(HIT) == HIT, "punch is only the arm swing");
            lua.run("hooks.UnhookAll()");

            // Mod menu > Flight > Anti kick: only the height changes.
            lua.run("hookfunction(Enum.Packet.Move_Player_Pos, function(packet) packet:Set('y', packet:Get('y') - 0.0313) end)");
            var lower = (ServerboundMovePlayerPacket) PacketHooks.onOutgoing(new ServerboundMovePlayerPacket.Pos(1, 100, 2, false, false));
            PacketHooks.posThisTick = false;
            var turned = (ServerboundMovePlayerPacket) PacketHooks.onOutgoing(new ServerboundMovePlayerPacket.PosRot(1, 100, 2, 30, 40, false, false));
            PacketHooks.posThisTick = false;
            for (var sent : List.of(lower, turned)) PacketChecks.check(sent.getX(0) == 1 && sent.getZ(0) == 2
                && Math.abs(sent.getY(0) - 99.9687) < 1e-9 && !sent.isOnGround(), "hook changed the position wrongly: " + sent.getX(0) + " " + sent.getY(0) + " " + sent.getZ(0) + " " + sent.isOnGround());
            PacketChecks.check(turned.getYRot(0) == 30 && turned.getXRot(0) == 40, "hook lost the rotation");
            lua.run("hooks.UnhookAll()");
            // A turn or a ground state is replaced by one packet with a position.
            lua.run("hookfunction('move_player', function(packet) local f = packet.Fields seen = (seen or 0) + 1 local ok, why = pcall(function() "
                + "assert(not f.hasPos and f.y == 0 and f.hasRot == (seen == 1) and f.onGround == false and f.horizontalCollision == true) if seen == 1 then assert(f.yRot == 30 and f.xRot == 40) end "
                + "packet:Cancel() local made = Services.PacketService.Create('move_player_pos_rot', {x = 1, y = 99.9687, z = 2, yRot = f.hasRot and f.yRot or 5, "
                + "xRot = f.hasRot and f.xRot or 6, onGround = false, horizontalCollision = true}, 'out') local g = Services.PacketService.GetFields(made) "
                + "assert(g.x == 1 and math.abs(g.y - 99.9687) < 1e-9 and g.z == 2 and g.yRot == (f.hasRot and f.yRot or 5) and g.onGround == false) end) problem = problem or not ok and why end, 'out')");
            boolean turn = PacketHooks.onOutgoing(new ServerboundMovePlayerPacket.Rot(30, 40, false, true)) == null
                & PacketHooks.onOutgoing(new ServerboundMovePlayerPacket.StatusOnly(false, true)) == null;
            lua.run("assert(not problem, problem) assert(seen == 2, seen); hooks.UnhookAll()");
            PacketChecks.check(turn, "a turn was not replaced");

            holds(lua);

            // A name that can never match has to say so. A right one stays quiet.
            lua.run("""
                warnings = {}
                for _, name in ipairs{"attack", "ServerboundAttackPacket", "move", "*", "set_health"} do hooks.HookPacket(name, function() end) end
                hooks.HookPacket(function() end)
                hooks.HookPacket(Enum.Packet.Attack, function() end, "out")
                ps.Block("attack") ps.Unblock("attack")
                assert(#warnings == 0, "warned about a real packet: " .. tostring(warnings[1]))
                hooks.HookPacket("Hit", function() end)
                assert(#warnings == 1 and warnings[1]:find('no packet matches "Hit"', 1, true) and warnings[1]:find('Did you mean "attack"?', 1, true), warnings[1])
                hooks.HookPacket("attack", function() end, "in")
                assert(#warnings == 2 and warnings[2]:find('attack is an outgoing packet. Use direction "out"', 1, true), warnings[2])
                ps.Block("atta") ps.Unblock("atta")
                assert(#warnings == 3 and warnings[3]:find("PacketService.Block", 1, true), warnings[3])
                warnings = {}
                hooks.UnhookAll()
                """);

            // Automatic critical hits used to hold the attack back and send it later without asking any hook.
            Class<?> mod = Class.forName("dev.luancher.mod.PlayerMods$Mod");
            var make = mod.getDeclaredConstructors()[0];
            make.setAccessible(true);
            Field mods = PlayerMods.class.getDeclaredField("MODS");
            mods.setAccessible(true);
            @SuppressWarnings("unchecked") var map = (Map<String, Object>) mods.get(null);
            map.put("criticals", make.newInstance(1, 1d));
            // A player on the ground is what makes the critical-hit path take over the packet.
            var player = empty(LocalPlayer.class);
            put(player, Entity.class, "onGround", true);
            Minecraft.getInstance().player = player;
            lua.run("hits=0; hooks.HookPacket('attack', function() hits=hits+1 return false end)");
            try { PacketChecks.check(PacketHooks.onOutgoing(HIT) == null, "criticals bypassed the hook"); }
            finally { map.remove("criticals"); Minecraft.getInstance().player = null; }
            lua.run("assert(hits==1, 'the hook never saw the attack'); hooks.UnhookAll()");
        } finally { instance.set(null, before); }
        System.out.println("PASS cancelling attacks and other actions by name, also with automatic criticals");
    }

    static Packet<?> click(int slot) {
        return new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(1, 5, (short) slot, (byte) 0,
            net.minecraft.world.inventory.ContainerInput.PICKUP, new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(),
            net.minecraft.network.HashedStack.EMPTY);
    }

    /** Clicks taken by Hold go out later: every one, once, in order, and only on the connection they were made for. */
    private static void holds(Lua51 lua) throws Exception {
        lua.run("held={}; hookfunction('container_click', function(p) held[#held+1]=p:Hold() end)");
        for (int i = 0; i < 60; i++) PacketChecks.check(PacketHooks.onOutgoing(click(i)) == null, "a held click was sent");
        PacketChecks.check(PacketHooks.onOutgoing(HIT) == HIT, "Hold touched another packet");
        lua.run("""
            assert(#held == 60 and held[60].Name == "container_click")
            for i = 1, 60 do assert(held[i]:Get("slotNum") == i - 1, "held click " .. i) end
            assert(held[1]:Send() == false, "sent without a connection")
            hooks.UnhookAll()
            -- An error after Hold lets the original through, so the copy must be dropped.
            logs = {}
            hookfunction('container_click', function(p) broken = p:Hold() error("after hold") end)
            """);
        var original = click(3);
        PacketChecks.check(PacketHooks.onOutgoing(original) == original, "an error in a hook lost the click");
        lua.run("assert(broken:Send() == false and #logs == 1) logs = {} hooks.UnhookAll()");

        // The short way: cancel, let through, change, and names in any form.
        lua.run("one = hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)");
        PacketChecks.check(PacketHooks.onOutgoing(HIT) == null, "hookfunction did not cancel the hit");
        lua.run("one:Unhook() hookfunction('attack', function() end)");
        PacketChecks.check(PacketHooks.onOutgoing(HIT) == HIT, "a hook that only looks must not stop the packet");
        lua.run("hooks.UnhookAll()");

        // Instant rebreak: a started dig can be read in the hook and sent as finished.
        var dig = new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
            net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
            new net.minecraft.core.BlockPos(4, 65, -7), net.minecraft.core.Direction.UP, 12);
        lua.run("""
            hookfunction(Enum.Packet.Player_Action, function(packet)
              if tostring(packet:Get("action")):find("START_DESTROY_BLOCK") then last = packet.Fields end
            end)
            """);
        PacketChecks.check(PacketHooks.onOutgoing(dig) == dig, "digging was stopped");
        lua.run("""
            assert(last and last.pos.X == 4 and last.pos.Y == 65 and last.pos.Z == -7, "block position")
            last.action = "STOP_DESTROY_BLOCK"
            local again = ps.Create("player_action", last, "out")
            assert(tostring(ps.GetField(again, "action")):find("STOP_DESTROY_BLOCK") and ps.GetField(again, "pos").Z == -7, "rebreak packet")
            hooks.UnhookAll()
            """);

        LuaScript owner = PacketChecks.owner, other = PacketChecks.second;
        Object here = new Object();
        var sent = new java.util.ArrayList<Packet<?>>();
        var ids = new java.util.ArrayList<Long>();
        var clicks = new java.util.ArrayList<Packet<?>>();
        for (int i = 0; i < 50; i++) {
            clicks.add(click(i));
            ids.add(PacketSpy.keep(clicks.get(i), true, owner, 0, 0));
            PacketSpy.hold(owner, ids.get(i), Map.of(), here);
        }
        PacketChecks.check(!PacketSpy.sendHeld(other, ids.get(0), here, sent::add), "another script sent it");
        for (long id : ids) PacketChecks.check(PacketSpy.sendHeld(owner, id, here, sent::add), "not sent");
        PacketChecks.check(sent.equals(clicks), "order of held clicks");
        for (long id : ids) PacketChecks.check(!PacketSpy.sendHeld(owner, id, here, sent::add), "sent twice");
        long old = PacketSpy.keep(click(1), true, owner, 0, 0);
        PacketSpy.hold(owner, old, Map.of(), here);
        PacketChecks.check(!PacketSpy.sendHeld(owner, old, new Object(), sent::add), "sent to another server");
        long cleared = PacketSpy.keep(click(1), true, owner, 0, 0);
        PacketSpy.hold(owner, cleared, Map.of(), here);
        PacketSpy.releaseHeld(owner);
        PacketChecks.check(!PacketSpy.sendHeld(owner, cleared, here, sent::add) && sent.size() == 50, "sent after Clear");
        System.out.println("PASS holding inventory clicks and sending them later");
    }

    /** tools/packet-names.txt feeds the editors and the handbook, so it has to match this version of the game. */
    static void names() throws Exception {
        var rows = new TreeSet<String>();
        for (Object row : LuancherApi.packetTypes()) {
            var m = (Map<?, ?>) row;
            rows.add(m.get("id") + "|" + m.get("dir") + "|" + m.get("class") + "|" + m.get("phase"));
        }
        PacketChecks.check(rows.size() > 200, "packet registry");
        Path file = Path.of("tools/packet-names.txt");
        var now = Files.exists(file) ? new TreeSet<>(Files.readAllLines(file).stream().filter(s -> !s.isBlank() && !s.startsWith("#")).toList()) : new TreeSet<String>();
        if (now.equals(rows)) return;
        Path fresh = Path.of("lua-mod/build/packet-tests/packet-names.txt");
        Files.write(fresh, rows);
        throw new AssertionError("tools/packet-names.txt is out of date. Copy the list from " + fresh);
    }
}
