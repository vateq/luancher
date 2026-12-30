package dev.luancher.mod;

import net.minecraft.core.SectionPos;
import net.minecraft.world.TickRateManager;
import party.iroiro.luajava.lua51.Lua51;

import java.util.HashMap;

public final class RoundEightChecks {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void packetFields() throws Exception {
        for (String packet : new String[]{
            "DamageEvent entityId sourceType sourceCauseId sourceDirectId sourcePosition",
            "TakeItemEntity itemId playerId amount", "SectionBlocksUpdate sectionPos positions", "BlockUpdate pos"
        }) {
            var fields = packet.split(" ");
            String name = "Clientbound" + fields[0] + "Packet";
            var type = Class.forName("net.minecraft.network.protocol.game." + name, false, RoundEightChecks.class.getClassLoader());
            check(PacketSpy.className(type).equals(name), "hook class");
            for (int i=1; i<fields.length; i++) type.getDeclaredField(fields[i]);
        }
        var section = SectionPos.of(-2, -3, 5);
        var origin = (java.util.Map<?,?>) PacketSpy.toLua(section, 1);
        check(origin.get("x").equals(-2.0) && origin.get("y").equals(-3.0) && origin.get("z").equals(5.0), "section origin");
        short packed = 0xabc;
        check(section.relativeToBlockX(packed) == -22 && section.relativeToBlockY(packed) == -36
            && section.relativeToBlockZ(packed) == 91, "packed XZY");
    }

    public static void main(String[] args) throws Exception {
        packetFields();
        var natives = new HashMap<String, LuaApi.Native>();
        LivingReads.register(natives);
        check(natives.size() == 5, "read registration");
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            for (var entry : natives.entrySet()) {
                var out = entry.getValue().call(null, lua);
                check(out.length == 1 && out[0] == null, entry.getKey());
            }
        }
        check(LivingReads.respawn(null)[0] == null, "missing respawn");
        var manager = new TickRateManager();
        manager.setTickRate(10);
        manager.setFrozen(true);
        manager.setFrozenTicksToRun(1);
        manager.tick();
        var lastStep = LivingReads.ticks(manager);
        check(lastStep.get("Frozen").equals(true) && lastStep.get("RunsNormally").equals(true)
            && lastStep.get("StepsRemaining").equals(0) && lastStep.get("TickRate").equals(10f), "final step");
        manager.tick();
        check(LivingReads.ticks(manager).get("RunsNormally").equals(false), "frozen");
        System.out.println("PASS living reads, no world and freeze with one simulation step");
    }
}
