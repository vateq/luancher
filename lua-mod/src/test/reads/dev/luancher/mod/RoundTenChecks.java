package dev.luancher.mod;

import java.util.Collection;

/** Check the Java log queue and the Lua scheduler together, including callbacks resumed on later ticks. */
public final class RoundTenChecks {
    private static void packetClasses() throws ReflectiveOperationException {
        var loader = RoundTenChecks.class.getClassLoader();
        for (String name : new String[]{"ServerboundPlayerActionPacket", "ServerboundUseItemOnPacket",
                "ServerboundUseItemPacket", "ClientboundBlockChangedAckPacket", "ServerboundAttackPacket",
                "ServerboundInteractPacket", "ServerboundContainerClickPacket", "ServerboundSelectTradePacket",
                "ServerboundPlaceRecipePacket"}) {
            var type = Class.forName("net.minecraft.network.protocol.game." + name, false, loader);
            if (!PacketSpy.className(type).equals(name)) throw new AssertionError("Unexpected capture class " + name);
            if ((name.startsWith("ServerboundUseItem") || name.equals("ServerboundPlayerActionPacket")
                    || name.equals("ClientboundBlockChangedAckPacket"))
                    && type.getDeclaredField("sequence").getType() != int.class)
                throw new AssertionError("Unexpected sequence type " + name);
        }
        System.out.println("PASS captured action class names and integer sequences in the client jar");
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        packetClasses();
        var console = ScriptManager.console();
        for (String delay : new String[]{"", "waitTicks(1)"}) {
            try {
                console.eval("""
                    count = 0
                    Services.Luancher.OnConsoleLog:Connect(function()
                      count = count + 1
                      %s
                      error("expected console failure")
                    end)
                    """.formatted(delay));
                if (console.lastError() != null || !console.isRunning()) throw new AssertionError(console.lastError());
                var events = (Collection<?>) ClientReads.field(LuaScript.class, console, "events");
                events.clear();
                LuaLog.info("probe", "one");
                for (int tick = 0; tick < 5; tick++) console.tick();
                if (!console.isRunning() || console.lastError() == null
                        || !console.lastError().contains("expected console failure"))
                    throw new AssertionError("Callback was lost or stopped the console");
                console.lua.getGlobal("count");
                double count = console.lua.toNumber(-1);
                console.lua.pop(1);
                if (count != 1 || !events.isEmpty() || LuaLog.QUIET.get())
                    throw new AssertionError("count=" + count + ", pending=" + events.size());
                LuaLog.info("probe", "two");
                if (events.size() != 1) throw new AssertionError("Unrelated log was suppressed");
            } finally {
                console.kill(null);
            }
        }
        System.out.println("PASS OnConsoleLog errors visible once, direct and delayed, with Java log delivery");
    }
}
