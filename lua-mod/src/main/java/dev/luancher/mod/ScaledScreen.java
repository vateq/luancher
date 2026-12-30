package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * Base for Luancher's own screens: everything is drawn at the LuaClient GUI scale (Ustawienia LuaClienta),
 * independent from Minecraft's GUI scale. Subclasses work in scaled coordinates only.
 */
public abstract class ScaledScreen extends Screen {
    private float f = 1, requested = 1;

    ScreenLayout.Panel panel() { return ScreenLayout.Panel.EDITOR; }

    protected ScaledScreen(Component title) { super(title); }

    protected float scale() { return f; }

    private ClientFeature feature() {
        return this instanceof ConsoleScreen ? ClientFeature.CONSOLE : ClientFeature.PANEL;
    }

    @Override
    protected final void init() { feature().run(this::initScaled); }

    private void initScaled() {
        requested = UiApi.factor();
        var view = panel().fit(width, height, requested);
        f = view.scale();
        width = view.width();
        height = view.height();
        onInit();
    }

    protected void onInit() {}

    /** Screens that take typed text must turn on SDL text input in Minecraft 26.3, or charTyped never arrives. */
    protected boolean wantsTextInput() { return false; }

    @Override
    public void added() {
        super.added();
        if (wantsTextInput()) ClientFeature.TEXT.run(() -> Minecraft.getInstance().textInputManager().startTextInput(this));
    }

    @Override
    public void removed() {
        if (wantsTextInput()) ClientFeature.TEXT.cleanup(() -> Minecraft.getInstance().textInputManager().stopTextInput(this));
        super.removed();
    }

    @Override
    public final void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var feature = feature();
        if (feature.disabled()) return;
        try {
            g.pose().pushMatrix();
            try {
                g.pose().scale(f, f);
                renderBackground(g, (int) (mouseX / f), (int) (mouseY / f), delta);
            } finally { g.pose().popMatrix(); }
        } catch (Throwable failure) { feature.fail(failure); }
    }

    protected void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {}

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var feature = feature();
        if (feature.disabled()) return;
        try {
            if (Math.abs(UiApi.factor() - requested) > 0.001) { rescale(); }
            g.pose().pushMatrix();
            try {
                g.pose().scale(f, f);
                render(g, (int) (mouseX / f), (int) (mouseY / f), delta);
            } finally { g.pose().popMatrix(); }
        } catch (Throwable failure) { feature.fail(failure); }
    }

    protected abstract void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);

    /** Re-applies the scale after it changed in the settings. */
    protected void rescale() {
        init(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
    }

    protected void tooltip(GuiGraphicsExtractor g, String text, int mx, int my) {
        g.setTooltipForNextFrame(font, Component.literal(text), (int) (mx * f), (int) (my * f));
    }

    @Override
    public final boolean keyPressed(KeyEvent e) {
        if (feature().handled(() -> onKeyPressed(e))) return true;
        // A broken screen must still allow Escape to close it.
        if (feature().disabled() && e.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            feature().cleanup(() -> minecraft.gui.setScreen(null));
            return true;
        }
        return false;
    }

    protected boolean onKeyPressed(KeyEvent e) { return super.keyPressed(e); }

    @Override
    public final boolean charTyped(CharacterEvent e) { return feature().handled(() -> onCharTyped(e)); }

    protected boolean onCharTyped(CharacterEvent e) { return super.charTyped(e); }

    private MouseButtonEvent scaled(MouseButtonEvent e) {
        return new MouseButtonEvent(e.x() / f, e.y() / f, e.buttonInfo());
    }

    @Override
    public final boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) { return feature().handled(() -> onMouseClicked(scaled(e), doubleClick)); }

    protected boolean onMouseClicked(MouseButtonEvent e, boolean doubleClick) { return false; }

    @Override
    public final boolean mouseReleased(MouseButtonEvent e) { return feature().handled(() -> onMouseReleased(scaled(e))); }

    protected boolean onMouseReleased(MouseButtonEvent e) { return false; }

    @Override
    public final boolean mouseDragged(MouseButtonEvent e, double dx, double dy) { return feature().handled(() -> onMouseDragged(scaled(e), dx / f, dy / f)); }

    protected boolean onMouseDragged(MouseButtonEvent e, double dx, double dy) { return false; }

    @Override
    public final boolean mouseScrolled(double mx, double my, double sx, double sy) { return feature().handled(() -> onMouseScrolled(mx / f, my / f, sx, sy)); }

    protected boolean onMouseScrolled(double mx, double my, double sx, double sy) { return false; }
}
