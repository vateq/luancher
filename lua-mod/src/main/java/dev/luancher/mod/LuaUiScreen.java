package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * CursorService.Unlock(): an invisible screen that frees the mouse so Lua UI can be clicked. The player can
 * still walk (movement keys are passed through), like an unlocked cursor in Roblox. Escape locks it again.
 */
public final class LuaUiScreen extends Screen {
    final LuaScript owner;

    private LuaUiScreen(LuaScript owner) {
        super(Component.literal("Lua UI"));
        this.owner = owner;
    }

    static void open(LuaScript owner) {
        Minecraft mc = Minecraft.getInstance();
        // In the main menu or with another menu open the cursor is already free: nothing to do.
        if (mc.player == null || mc.gui.screen() != null) return;
        mc.gui.setScreen(new LuaUiScreen(owner));
    }

    static void close() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof LuaUiScreen) mc.gui.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // Nothing: the game and the Lua UI (drawn by the HUD) stay fully visible.
    }

    @Override
    public void tick() {
        if (!ClientFeature.UI_INPUT.disabled()) ClientFeature.UI_INPUT.run(this::updateKeys);
        if (ClientFeature.UI_INPUT.disabled()) ClientFeature.UI_INPUT.cleanup(LuaUiScreen::close);
    }

    private void updateKeys() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) { onClose(); return; }
        boolean typing = UiApi.hasFocusedTextBox();
        KeyMapping[] keys = {mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight,
            mc.options.keyJump, mc.options.keyShift, mc.options.keySprint};
        for (KeyMapping k : keys) {
            InputConstants.Key key = InputConstants.getKey(k.saveString());
            boolean down = !typing && key != null && key.getType() == InputConstants.Type.KEYBOARD && InputConstants.isKeyDown(key.getValue());
            k.setDown(down || Controls.scriptHolds(k));      // keys held by scripts keep walking too
        }
    }

    private static double sx(double v) { return v / UiApi.factor(); }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        ClientFeature.UI_INPUT.run(() -> UiApi.mouseDown(sx(e.x()), sx(e.y()), Ui.luaButton(e)));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        ClientFeature.UI_INPUT.run(() -> UiApi.mouseUp(sx(e.x()), sx(e.y()), Ui.luaButton(e)));
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        ClientFeature.UI_INPUT.run(() -> UiApi.mouseDrag(sx(e.x()), sx(e.y())));
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sxAmount, double syAmount) {
        ClientFeature.UI_INPUT.run(() -> UiApi.scroll(sx(mx), sx(my), syAmount));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (ClientFeature.UI_INPUT.handled(() -> UiApi.key(e.key(), e.hasControlDown(), e.hasShiftDown()))) return true;
        if (e.key() == InputConstants.KEY_ESCAPE) { onClose(); return true; }
        // Luancher's own keys keep working while the cursor is free.
        if (LuancherMod.openPanel != null && LuancherMod.openPanel.matches(e)) { ClientFeature.PANEL.run(ScriptsScreen::open); return true; }
        if (LuancherMod.openConsole != null && LuancherMod.openConsole.matches(e)) { ClientFeature.CONSOLE.run(() -> minecraft.gui.setScreen(new ConsoleScreen(null))); return true; }
        return false;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        return ClientFeature.UI_INPUT.handled(() -> e.isAllowedChatCharacter() && UiApi.typed(e.codepointAsString()));
    }

    @Override
    public void removed() {
        ClientFeature.UI_INPUT.cleanup(UiApi::forgetInput);
        ClientFeature.KEYS.cleanup(KeyMapping::releaseAll);
        ClientFeature.EVENTS.run(() -> ScriptManager.broadcast("cursorlocked"));
    }

    @Override
    public void onClose() {
        ClientFeature.UI_INPUT.cleanup(LuaUiScreen::close);
    }
}
