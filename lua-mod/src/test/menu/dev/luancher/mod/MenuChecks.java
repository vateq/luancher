package dev.luancher.mod;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

public final class MenuChecks {
    public static void main(String[] args) throws Exception {
        DoubleChecks.verify();
        var mc = Minecraft.getInstance();
        if (mc.level != null || mc.player != null || mc.gui.screen() == null) throw new AssertionError("Expected main menu");
        new LuancherMod();
        LuancherMod.openPanel = new KeyMapping();
        LuancherMod.openConsole = new KeyMapping();
        LuancherMod.stopAll = new KeyMapping();
        ActionApi.startTick(mc);
        PacketHooks.beforeTick();
        LuancherMod.endTick(mc);
        var autorun = ScriptManager.class.getDeclaredField("autorunDone");
        autorun.setAccessible(true);
        if (!autorun.getBoolean(null) || GameState.inGame() || ScriptManager.runningCount() != 0)
            throw new AssertionError("Unexpected first tick state");
        for (var f : ClientFeature.values()) if (f.disabled()) throw new AssertionError("Startup disabled " + f);
        System.out.println("Menu checks passed: empty autorun and first tick without world");
        StartupScenarioChecks.run();
        EngineChecks.subscriptions();
        ResourceChecks.run();
        DiagnosticsChecks.run();
        ExecutionChecks.run();
        if (LuaLog.snapshot().stream().anyMatch(e -> e.text().contains("CLEANUP failed")))
            throw new AssertionError("Resource cleanup logged a failure");
    }
}
