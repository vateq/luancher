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
    static KeyMapping openConsole;
    static KeyMapping openPanel;
    static KeyMapping stopAll;

    @Override
    public void onInitializeClient() {
        ClientFeature.KEYS.run(LuancherMod::registerKeys);
        ClientFeature.THEME.run(Ui::loadTheme);
        ClientFeature.SCRIPT_TICK.run(ScriptManager::init);
        ClientFeature.COMMANDS.run(ExtraApi::init);
        ClientFeature.ACTIONS.run(ActionApi::init);
        ClientFeature.BRIDGE.run(Bridge::start);
        ClientFeature.MENUS.run(Overlay::init);

        try { ClientTickEvents.START_CLIENT_TICK.register(mc -> ClientFeature.PACKET_TICK.run(PacketHooks::beforeTick)); }
        catch (Throwable failure) { ClientFeature.PACKET_TICK.fail(failure); }
        try { ClientTickEvents.END_CLIENT_TICK.register(LuancherMod::endTick); }
        catch (Throwable failure) { ClientFeature.SCRIPT_TICK.fail(failure); }
        ClientFeature.CHAT.run(LuancherMod::registerMessages);
        ClientFeature.HUD.run(() -> HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("luancher", "overlay"),
            (g, tracker) -> ClientFeature.HUD.accept(g, LuancherMod::drawHud)));
    }

    private static void registerKeys() {
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("luancher", "scripts"));
        openConsole = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.console", InputConstants.KEY_F9, category));
        openPanel = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.panel", InputConstants.KEY_RSHIFT, category));
        stopAll = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.luancher.stop_all", InputConstants.KEY_END, category));
    }

    private static void registerMessages() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) ClientFeature.CHAT.run(() ->
                ScriptManager.broadcast("chat", message.getString(), "system", ChatMessages.describe(message, "system", 0)));
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) ->
            ClientFeature.CHAT.run(() -> ScriptManager.broadcast("chat", message.getString(),
                sender == null ? "" : sender.name(), ChatMessages.describe(message, "player", 0))));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) ->
            ClientFeature.CONNECTION.run(() -> ScriptManager.broadcast("join")));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            ClientFeature.CONNECTION.cleanup(Controls::releaseAll);
            ClientFeature.CONNECTION.cleanup(ServicesApi::onLeave);
            ClientFeature.CHAT.cleanup(ChatMessages::onLeave);
            ClientFeature.CONNECTION.cleanup(() -> ScriptManager.broadcast("leave"));
        });
    }

    static void endTick(Minecraft mc) {
        ClientFeature.SILENT_LOOK.accept(mc, SilentLook::tick);
        ClientFeature.EVENTS.accept(mc, Events::tick);
        if (openConsole != null) ClientFeature.CONSOLE.accept(mc, client -> {
            while (openConsole.consumeClick()) client.gui.setScreen(new ConsoleScreen(client.gui.screen()));
        });
        if (openPanel != null) ClientFeature.PANEL.run(() -> {
            while (openPanel.consumeClick()) ScriptsScreen.open();
        });
        if (stopAll != null) ClientFeature.CLEAR.cleanup(() -> {
            while (stopAll.consumeClick()) ScriptManager.reset();
        });
        ClientFeature.SCRIPT_TICK.accept(mc, ScriptManager::tick);
        ClientFeature.SERVICES.accept(mc, ServicesApi::tick);
        ClientFeature.SWARM.run(Swarm::tick);
        ClientFeature.SELF_TEST.accept(mc, SelfTest::tick);
    }

    /** The watermark in the top left corner: the Luancher logo (in the theme colour), the name and the mLua version. */
    private static void drawLogo(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font) {
        int x = 3, y = 3, size = 11;
        int px = size * Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, Logo.texture(px), x, y, 0, 0, size, size, px, px, px, px);
        Ui.text(g, font, "Luancher", x + size + 4, y + 2, 0xE6FFFFFF, true);
        int w = Ui.width(font, "Luancher");
        Ui.text(g, font, LuancherApi.MLUA_VERSION, x + size + 8 + w, y + 2, (Ui.ACCENT & 0xFFFFFF) | 0x99000000, true);
    }

    private static void logo(GuiGraphicsExtractor g) {
        var mc = Minecraft.getInstance();
        if (!mc.getDebugOverlay().showDebugScreen()) drawLogo(g, mc.font);
    }

    private static void drawHud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
        for (LuaScript s : ScriptManager.executions()) {
            for (LuaScript.HudText t : s.hud.values()) Ui.text(g, font, t.text(), t.x(), t.y(), 0xFF000000 | t.color(), true);
        }
        if (ClientConfig.get().showLogo) ClientFeature.LOGO.accept(g, LuancherMod::logo);
        ClientFeature.DEBUG_HUD.accept(g, DebugHud::draw);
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
