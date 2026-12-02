package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * Developer self-test, off unless the game starts with -Dluancher.selftest=true.
 * Once in a world it walks through the Luancher screens, clicks Lua UI and a ghost chest, and saves screenshots.
 */
final class SelfTest {
    private SelfTest() {}

    static final boolean ENABLED = Boolean.getBoolean("luancher.selftest");
    private static int ticksInWorld;

    static void tick(Minecraft mc) {
        if (!ENABLED || mc.player == null) return;
        ticksInWorld++;
        switch (ticksInWorld) {
            case 140 -> shot(mc, "ui");
            case 150 -> { double[] c = UiApi.testButtonCenter(); if (c != null) realClick(mc, c[0], c[1]); }
            case 165 -> shot(mc, "ui-click");
            case 180 -> ScriptsScreen.openFile("test_api.lua");
            case 190 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p && p.testEditor() instanceof CodeEditor ce) ce.typeForTest("\nlocal x = Services.Pl");
                LuaLog.info("selftest", "Text input (SDL text input): " + textInputOn(mc));
            }
            case 215 -> shot(mc, "editor");
            case 230 -> mc.gui.setScreen(new SettingsScreen(null));
            case 250 -> shot(mc, "settings");
            case 260 -> { mc.gui.setScreen(null); ScriptManager.broadcast("selftest_ghost"); }
            case 290 -> shot(mc, "ghost-chest");
            case 300 -> { if (mc.gui.screen() instanceof GhostInventoryScreen g) g.testClick(8); }
            case 320 -> { if (mc.gui.screen() instanceof GhostInventoryScreen g) g.onClose(); }
            case 340 -> ScriptsScreen.open();
            case 345 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p) {
                    double[] c = p.testNodeCenter("blocks.lua");
                    if (c != null) realClick(mc, c[0], c[1]);
                }
            }
            case 348 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p) {
                    double[] c = p.testRunCenter();
                    LuaLog.info("selftest", "Tab after clicking the file: " + (p.testEditor() == null ? "none" : p.testEditor().fileName));
                    if (c != null) realClick(mc, c[0], c[1]);
                }
            }
            case 352 -> LuaLog.info("selftest", "Panel: blocks.lua after clicking ▶ " + (ScriptManager.runningCount("blocks.lua") > 0 ? "RUNNING (click OK)" : "NOT RUNNING (click FAIL)"));
            case 360 -> shot(mc, "panel");
            case 380 -> mc.gui.setScreen(new ConsoleScreen(null));
            case 400 -> shot(mc, "console");
            case 420 -> {
                try {
                    java.nio.file.Files.writeString(ScriptManager.scriptsDir().resolve("tr_test.lua"),
                        "local n = 0\nfor i = 1, 3 do\n  n = n + i\nend\nprint(\"sum \" .. n)\n");
                } catch (Exception e) { LuaLog.warn("selftest", "write: " + e); }
                ScriptManager.refresh();
                ScriptsScreen.openFile("tr_test.lua");
            }
            case 430 -> { if (mc.gui.screen() instanceof ScriptsScreen p) { double[] c = p.testLangCenter(2); if (c != null) realClick(mc, c[0], c[1]); } }
            case 500 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p) {
                    LuaLog.info("selftest", "Language switch to Python: tab " + (p.testEditor() == null ? "none" : p.testEditor().fileName));
                    shot(mc, "lang-python");
                    double[] c = p.testLangCenter(0);
                    if (c != null) realClick(mc, c[0], c[1]);
                }
            }
            case 580 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p) {
                    LuaLog.info("selftest", "Language switch to blocks: tab " + (p.testEditor() == null ? "none" : p.testEditor().fileName));
                    shot(mc, "lang-blocks");
                    double[] c = p.testLangCenter(1);
                    if (c != null) realClick(mc, c[0], c[1]);
                }
            }
            case 650 -> {
                if (mc.gui.screen() instanceof ScriptsScreen p) LuaLog.info("selftest", "Language switch to Lua: tab "
                    + (p.testEditor() == null ? "none" : p.testEditor().fileName + " | " + p.testEditor().code().replace("\n", " / ")));
                shot(mc, "lang-lua");
            }
            case 670 -> { mc.gui.setScreen(null); ScriptManager.broadcast("selftest_done"); }
            default -> { }
        }
    }

    /** A click through Minecraft's real mouse handler, like a physical mouse. x, y in Luancher GUI coordinates. */
    private static void realClick(Minecraft mc, double x, double y) {
        double s = ClientConfig.get().guiScale;
        long h = mc.getWindow().handle();
        mc.mouseHandler.onMove(h, x * s, y * s, 0, 0);
        mc.mouseHandler.onMove(h, x * s, y * s, 0, 0);
        var left = new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0);
        mc.mouseHandler.onButton(h, left, 1);
        mc.mouseHandler.onButton(h, left, 0);
    }

    private static String textInputOn(Minecraft mc) {
        try {
            var f = com.mojang.blaze3d.platform.TextInputManager.class.getDeclaredField("textInputEnabled");
            f.setAccessible(true);
            return f.getBoolean(mc.textInputManager()) ? "ON (OK)" : "OFF (FAIL)";
        } catch (Exception e) {
            return "unknown: " + e;
        }
    }

    private static void shot(Minecraft mc, String what) {
        LuaLog.info("selftest", "Screenshot: " + what + " | " + UiApi.debugDump());
        Screenshot.grab(mc, false);
    }
}
