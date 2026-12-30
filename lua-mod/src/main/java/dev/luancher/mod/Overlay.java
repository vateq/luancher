package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/**
 * Hooks into every Minecraft screen: Lua UI drawn above inventories, chests and chat (and clickable there),
 * the debug slot numbers, and the Luancher button plus Right Shift in the main menu.
 */
final class Overlay {
    private Overlay() {}

    static void init() {
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> ClientFeature.MENUS.run(() -> {
            // End stops every script on every screen: inventory, menus, the script panel and the console.
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, e) -> {
                if (LuancherMod.stopAll == null || !LuancherMod.stopAll.matches(e) || e.hasShiftDown() || e.hasControlDown() || namesKey(s)) return true;
                ClientFeature.CLEAR.cleanup(ScriptManager::clear);
                return false;
            });
            if (screen instanceof ScaledScreen || screen instanceof LuaUiScreen) return;
            if (screen instanceof TitleScreen) {
                Screens.getWidgets(screen).add(Button.builder(Component.literal("◆ Luancher Lua"), b -> ClientFeature.PANEL.run(ScriptsScreen::open))
                    .bounds(4, 4, 110, 20).build());
                Screens.getWidgets(screen).add(Button.builder(Component.literal("Console (F9)"), b -> ClientFeature.CONSOLE.run(() -> mc.gui.setScreen(new ConsoleScreen(screen))))
                    .bounds(118, 4, 80, 20).build());
            }
            // The Luancher panel (Right Shift) and the Lua console (F9) open from every menu: main menu, singleplayer,
            // multiplayer, settings, pause, inventory... Not while typing (chat, text fields, sign editing).
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, e) -> ClientFeature.UI_INPUT.allow(() -> {
                if (UiApi.hasFocusedTextBox() || s instanceof net.minecraft.client.gui.screens.ChatScreen || typing(s)) return true;
                if (LuancherMod.openConsole != null && LuancherMod.openConsole.matches(e)) { Minecraft.getInstance().gui.setScreen(new ConsoleScreen(s)); return false; }
                if (LuancherMod.openPanel != null && LuancherMod.openPanel.matches(e)) { ScriptsScreen.open(); return false; }
                return true;
            }));
            ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> {
                if (ClientConfig.get().debugSlots && s instanceof AbstractContainerScreen<?> acs)
                    ClientFeature.DEBUG_HUD.run(() -> drawSlotIds(g, acs));
                UiApi.draw(g);
            });
            ScreenMouseEvents.allowMouseClick(screen).register((s, e) -> ClientFeature.UI_INPUT.allow(() -> {
                float f = UiApi.factor();
                return !UiApi.mouseDown(e.x() / f, e.y() / f, Ui.luaButton(e));
            }));
            ScreenMouseEvents.allowMouseRelease(screen).register((s, e) -> ClientFeature.UI_INPUT.allow(() -> {
                boolean mine = UiApi.capturing();
                float f = UiApi.factor();
                UiApi.mouseUp(e.x() / f, e.y() / f, Ui.luaButton(e));
                return !mine;
            }));
            ScreenMouseEvents.allowMouseDrag(screen).register((s, e, dx, dy) -> ClientFeature.UI_INPUT.allow(() -> {
                if (!UiApi.capturing()) return true;
                float f = UiApi.factor();
                UiApi.mouseDrag(e.x() / f, e.y() / f);
                return false;
            }));
            ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, sx, sy) -> ClientFeature.UI_INPUT.allow(() -> {
                float f = UiApi.factor();
                return !UiApi.scroll(mx / f, my / f, sy);
            }));
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, e) ->
                ClientFeature.UI_INPUT.allow(() -> !UiApi.hasFocus() || !UiApi.key(e.key(), e.hasControlDown(), e.hasShiftDown())));
            ScreenKeyboardEvents.allowCharType(screen).register((s, e) ->
                ClientFeature.UI_INPUT.allow(() -> !(UiApi.hasFocusedTextBox() && e.isAllowedChatCharacter() && UiApi.typed(e.codepointAsString()))));
            ScreenEvents.remove(screen).register(s -> ClientFeature.UI_INPUT.cleanup(UiApi::forgetInput));
        }));
    }

    /** A text field of the menu has the keyboard (e.g. the server address box): keys go there. */
    private static boolean typing(Screen s) {
        var f = s.getFocused();
        return f instanceof net.minecraft.client.gui.components.EditBox eb && eb.isFocused()
            || f instanceof net.minecraft.client.gui.components.MultiLineEditBox;
    }

    /** Screens where End moves the caret in a short text field, or is being chosen as a key. */
    private static boolean namesKey(Screen s) {
        return UiApi.hasFocusedTextBox() || typing(s) || s instanceof net.minecraft.client.gui.screens.ChatScreen
            || s instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
            || s instanceof net.minecraft.client.gui.screens.options.controls.KeyBindsScreen keys && keys.selectedKey != null
            || s instanceof ScriptsScreen panel && panel.typingName();
    }

    /** True when the HUD pass should draw Lua UI (screens with the overlay draw it themselves, on top). */
    static boolean hudDrawsUi() {
        Screen s = Minecraft.getInstance().gui.screen();
        return s == null || s instanceof LuaUiScreen || s instanceof ScaledScreen;
    }

    /** Debug: Lua slot numbers on player slots (1-9 hotbar, 10-36 backpack, 37-40 armor, 41 off hand), container slot numbers in yellow. */
    private static void drawSlotIds(GuiGraphicsExtractor g, AbstractContainerScreen<?> screen) {
        var acc = (dev.luancher.mod.mixin.ContainerScreenAccessor) screen;
        var font = Minecraft.getInstance().font;
        var slots = screen.getMenu().slots;
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            boolean player = slot.container instanceof Inventory;
            String label = player ? String.valueOf(slot.getContainerSlot() + 1) : String.valueOf(i + 1);
            int x = acc.luancher$left() + slot.x, y = acc.luancher$top() + slot.y;
            g.pose().pushMatrix();
            try {
                g.pose().translate(x, y);
                g.pose().scale(0.5f, 0.5f);
                g.fill(0, 0, Ui.width(font, label) + 2, 9, 0xC0000000);
                Ui.text(g, font, label, 1, 1, player ? 0xFF7CFFB0 : 0xFFFFD34D, false);
            } finally { g.pose().popMatrix(); }
        }
    }
}
