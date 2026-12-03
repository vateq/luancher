package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Entry point: key bindings, the client tick loop and the HUD overlay. */
public final class LuancherMod implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("luancher", "scripts"));

    static KeyMapping openConsole;
    static KeyMapping openPanel;
    static KeyMapping stopAll;

    @Override
    public void onInitializeClient() {
        openConsole = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.console", InputConstants.KEY_F9, CATEGORY));
        openPanel = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.panel", InputConstants.KEY_RSHIFT, CATEGORY));
        stopAll = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.stop_all", InputConstants.KEY_END, CATEGORY));

        ScriptManager.init();
        ExtraApi.init();
        ActionApi.init();
        Bridge.start();
        Overlay.init();

        ClientTickEvents.START_CLIENT_TICK.register(mc -> PacketHooks.beforeTick());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            SilentLook.tick(mc);
            Events.tick(mc);
            while (openConsole.consumeClick()) mc.gui.setScreen(new ConsoleScreen(mc.gui.screen()));
            while (openPanel.consumeClick()) ScriptsScreen.open();
            while (stopAll.consumeClick()) ScriptManager.reset();
            ScriptManager.tick(mc);
            ServicesApi.tick(mc);
            Swarm.tick();
            SelfTest.tick(mc);
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) ScriptManager.broadcast("chat", message.getString(), "system", ChatMessages.describe(message, "system", 0));
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) ->
            ScriptManager.broadcast("chat", message.getString(), sender == null ? "" : sender.name(), ChatMessages.describe(message, "player", 0)));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> ScriptManager.broadcast("join"));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            Controls.releaseAll();
            ServicesApi.onLeave();
            ChatMessages.onLeave();
            ScriptManager.broadcast("leave");
        });

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("luancher", "overlay"), (g, tracker) -> drawHud(g));
    }

    /** The small logo in the top left corner: a green diamond, the name and the mLua version. */
    private static void drawLogo(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font) {
        int x = 4, y = 4;
        int s = 3;
        // diamond made of rows
        for (int i = 0; i <= s; i++) {
            g.fill(x + s - i, y + i, x + s + i + 1, y + i + 1, Ui.ACCENT);
            g.fill(x + s - i, y + 2 * s - i, x + s + i + 1, y + 2 * s - i + 1, Ui.ACCENT_DARK);
        }
        Ui.text(g, font, "Luancher", x + 2 * s + 5, y - 1, 0xE6FFFFFF, true);
        int w = Ui.width(font, "Luancher");
        Ui.text(g, font, LuancherApi.MLUA_VERSION, x + 2 * s + 9 + w, y - 1, (Ui.ACCENT & 0xFFFFFF) | 0x99000000, true);
    }

    private static void drawHud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
        for (LuaScript s : ScriptManager.executions()) {
            for (LuaScript.HudText t : s.hud.values()) Ui.text(g, font, t.text(), t.x(), t.y(), 0xFF000000 | t.color(), true);
        }
        if (ClientConfig.get().showLogo && !mc.getDebugOverlay().showDebugScreen()) drawLogo(g, font);
        DebugHud.draw(g);
        if (Overlay.hudDrawsUi()) UiApi.draw(g);
        long running = ScriptManager.runningCount();
        if (running > 0 && ClientConfig.get().showIndicator) {
            // Always-visible automation indicator, as promised in the plan.
            String label = "◆ Lua: " + running + (Controls.heldCount() > 0 ? " · controlling" : "");
            int w = Ui.width(font, label);
            // Bottom-right corner: clear of vanilla toasts (top-right) and the hotbar (bottom-center).
            int x = g.guiWidth() - w - 6;
            int y = g.guiHeight() - 14;
            g.fill(x - 4, y - 2, x + w + 4, y + 10, 0x90000000);
            Ui.text(g, font, label, x, y, Controls.heldCount() > 0 ? Ui.WARN : Ui.ACCENT, false);
        }
    }
}
