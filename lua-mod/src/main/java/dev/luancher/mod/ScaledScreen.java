package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Base for Luancher's own screens: everything is drawn at the LuaClient GUI scale (Ustawienia LuaClienta),
 * independent from Minecraft's GUI scale. Subclasses work in scaled coordinates only.
 */
public abstract class ScaledScreen extends Screen {
    private float f = 1;

    protected ScaledScreen(Component title) { super(title); }

    protected float scale() { return f; }

    @Override
    protected final void init() {
        f = UiApi.factor();
        width = Math.max(1, (int) (width / f));
        height = Math.max(1, (int) (height / f));
        onInit();
    }

    protected void onInit() {}

    /** Screens that take typed text must turn on SDL text input in Minecraft 26.3, or charTyped never arrives. */
    protected boolean wantsTextInput() { return false; }

    @Override
    public void added() {
        super.added();
        if (wantsTextInput()) Minecraft.getInstance().textInputManager().startTextInput(this);
    }

    @Override
    public void removed() {
        if (wantsTextInput()) Minecraft.getInstance().textInputManager().stopTextInput(this);
        super.removed();
    }

    @Override
    public final void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        g.pose().pushMatrix();
        g.pose().scale(f, f);
        renderBackground(g, (int) (mouseX / f), (int) (mouseY / f), delta);
        g.pose().popMatrix();
    }

    protected void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {}

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (Math.abs(UiApi.factor() - f) > 0.001) { rescale(); }
        g.pose().pushMatrix();
        g.pose().scale(f, f);
        render(g, (int) (mouseX / f), (int) (mouseY / f), delta);
        g.pose().popMatrix();
    }

    protected abstract void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);

    /** Re-applies the scale after it changed in the settings. */
    protected void rescale() {
        init(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
    }

    protected void tooltip(GuiGraphicsExtractor g, String text, int mx, int my) {
        g.setTooltipForNextFrame(font, Component.literal(text), (int) (mx * f), (int) (my * f));
    }

    private MouseButtonEvent scaled(MouseButtonEvent e) {
        return new MouseButtonEvent(e.x() / f, e.y() / f, e.buttonInfo());
    }

    @Override
    public final boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) { return onMouseClicked(scaled(e), doubleClick); }

    protected boolean onMouseClicked(MouseButtonEvent e, boolean doubleClick) { return false; }

    @Override
    public final boolean mouseReleased(MouseButtonEvent e) { return onMouseReleased(scaled(e)); }

    protected boolean onMouseReleased(MouseButtonEvent e) { return false; }

    @Override
    public final boolean mouseDragged(MouseButtonEvent e, double dx, double dy) { return onMouseDragged(scaled(e), dx / f, dy / f); }

    protected boolean onMouseDragged(MouseButtonEvent e, double dx, double dy) { return false; }

    @Override
    public final boolean mouseScrolled(double mx, double my, double sx, double sy) { return onMouseScrolled(mx / f, my / f, sx, sy); }

    protected boolean onMouseScrolled(double mx, double my, double sx, double sy) { return false; }
}
