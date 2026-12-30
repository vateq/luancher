package dev.luancher.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** Luancher settings: GUI scale independent from Minecraft, editor options, indicator. */
public final class SettingsScreen extends ScaledScreen {
    @Override ScreenLayout.Panel panel() { return ScreenLayout.Panel.SETTINGS; }

    private final Screen parent;
    private final ClientConfig cfg = ClientConfig.get();
    private double pendingScale;
    private int dragging = -1;

    private static final int W = 270, ROW = 26, H = 382;
    private static final double MIN_SIZE = 0.75, MAX_SIZE = 4;

    private void applySize(double v) {
        pendingScale = Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(v * 20) / 20.0));
        cfg.uiSize = pendingScale;
        cfg.save();
    }

    SettingsScreen(Screen parent) {
        super(Component.literal("Luancher settings"));
        this.parent = parent;
        this.pendingScale = cfg.uiSize;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    private int left() { return (width - W) / 2; }

    private int top() { return Math.max(10, (height - H - 4) / 2); }

    @Override
    protected void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, 0xA0080A0F);
    }

    @Override
    protected void render(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int x = left(), y = top();
        Ui.panel(g, x, y, W, H, Ui.BG);
        Ui.text(g, font, "Luancher settings", x + 10, y + 9, Ui.TEXT);
        Ui.text(g, font, "separate from Minecraft's own options", x + 10, y + 20, Ui.MUTED);
        g.fill(x + 1, y + 32, x + W - 1, y + 33, Ui.BORDER);
        int ry = y + 40;
        slider(g, mx, my, 0, ry, "Luancher UI size", pendingScale, MIN_SIZE, MAX_SIZE, String.format(Locale.ROOT, "%.2f", pendingScale) + (pendingScale == 2 ? " (default)" : ""));
        slider(g, mx, my, 1, ry + ROW, "Editor text size", cfg.editorScale, 0.5, 3, String.format(Locale.ROOT, "%.1fx", cfg.editorScale));
        slider(g, mx, my, 2, ry + ROW * 2, "Indent (Tab)", cfg.editorTabSize, 1, 8, cfg.editorTabSize + " spaces");
        toggle(g, mx, my, ry + ROW * 3, "Editor completions", cfg.editorAutocomplete);
        toggle(g, mx, my, ry + ROW * 4, "\"◆ Lua\" indicator on screen", cfg.showIndicator);
        toggle(g, mx, my, ry + ROW * 5, "Debug: slot numbers in inventories", cfg.debugSlots);
        toggle(g, mx, my, ry + ROW * 6, "Smooth font (sharp at every size)", cfg.smoothFont);
        toggle(g, mx, my, ry + ROW * 7, "Debug: target block (what you look at)", cfg.debugTargetBlock);
        toggle(g, mx, my, ry + ROW * 8, "Debug: target entity", cfg.debugTargetEntity);
        toggle(g, mx, my, ry + ROW * 9, "Debug: your position, velocity, rotation", cfg.debugPlayer);
        toggle(g, mx, my, ry + ROW * 10, "Luancher logo in the top left corner", cfg.showLogo);
        Ui.text(g, font, Ui.fit(font, "Minecraft GUI scale " + minecraft.getWindow().getGuiScale() + ", Luancher " + String.format(Locale.ROOT, "%.2f", cfg.uiSize)
            + (cfg.smoothFont ? "" : "  (pixel font: use 1, 2, 3 or 4)"), W - 20), x + 10, ry + ROW * 11 + 2, Ui.MUTED);
        int by = y + H - 26;
        int bw = (W - 30) / 4;
        String[] steps = {"−", "+", "Reset"};
        for (int i = 0; i < 3; i++) Ui.button(g, font, x + 10 + i * (bw + 5), by, bw, 18, steps[i], Ui.inside(mx, my, x + 10 + i * (bw + 5), by, bw, 18), 0);
        Ui.button(g, font, x + 10 + 3 * (bw + 5), by, bw, 18, "Done", Ui.inside(mx, my, x + 10 + 3 * (bw + 5), by, bw, 18), Ui.ACCENT);
    }

    private void slider(GuiGraphicsExtractor g, int mx, int my, int index, int y, String label, double value, double min, double max, String shown) {
        int x = left() + 10, w = W - 20;
        Ui.text(g, font, label, x, y, Ui.TEXT);
        Ui.text(g, font, shown, x + w - Ui.width(font, shown), y, Ui.ACCENT);
        int ty = y + 13;
        g.fill(x, ty, x + w, ty + 4, 0xFF3A4256);
        int fx = x + (int) Math.round((value - min) / (max - min) * w);
        g.fill(x, ty, fx, ty + 4, Ui.ACCENT_DARK);
        boolean hover = Ui.inside(mx, my, x, y, w, 20) || dragging == index;
        g.fill(fx - 2, ty - 3, fx + 2, ty + 7, hover ? 0xFFFFFFFF : Ui.ACCENT);
    }

    private void toggle(GuiGraphicsExtractor g, int mx, int my, int y, String label, boolean on) {
        int x = left() + 10, w = W - 20;
        if (Ui.inside(mx, my, x - 2, y - 2, w + 4, 18)) g.fill(x - 2, y - 2, x + w + 2, y + 16, 0x20FFFFFF);
        Ui.text(g, font, label, x, y + 3, Ui.TEXT);
        Ui.toggle(g, x + w - 18, y + 2, on);
    }

    private void setSlider(int index, double mx) {
        int x = left() + 10, w = W - 20;
        double t = Math.max(0, Math.min(1, (mx - x) / w));
        switch (index) {
            case 0 -> pendingScale = Math.round((MIN_SIZE + t * (MAX_SIZE - MIN_SIZE)) * 20) / 20.0;
            case 1 -> cfg.editorScale = Math.round((0.5 + t * 2.5) * 10) / 10.0;
            case 2 -> cfg.editorTabSize = (int) Math.round(1 + t * 7);
            default -> { }
        }
    }

    @Override
    protected boolean onMouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mx = e.x(), my = e.y();
        int x = left() + 10, w = W - 20, ry = top() + 40;
        for (int i = 0; i < 3; i++) {
            if (Ui.inside(mx, my, x, ry + ROW * i, w, 20)) { dragging = i; setSlider(i, mx); return true; }
        }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 3 - 2, w + 4, 18)) { cfg.editorAutocomplete = !cfg.editorAutocomplete; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 4 - 2, w + 4, 18)) { cfg.showIndicator = !cfg.showIndicator; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 5 - 2, w + 4, 18)) { cfg.debugSlots = !cfg.debugSlots; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 6 - 2, w + 4, 18)) { cfg.smoothFont = !cfg.smoothFont; SmoothFont.reset(); cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 7 - 2, w + 4, 18)) { cfg.debugTargetBlock = !cfg.debugTargetBlock; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 8 - 2, w + 4, 18)) { cfg.debugTargetEntity = !cfg.debugTargetEntity; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 9 - 2, w + 4, 18)) { cfg.debugPlayer = !cfg.debugPlayer; cfg.save(); return true; }
        if (Ui.inside(mx, my, x - 2, ry + ROW * 10 - 2, w + 4, 18)) { cfg.showLogo = !cfg.showLogo; cfg.save(); return true; }
        int by = top() + H - 26, bw = (W - 30) / 4;
        for (int i = 0; i < 4; i++) {
            if (!Ui.inside(mx, my, left() + 10 + i * (bw + 5), by, bw, 18)) continue;
            switch (i) {
                case 0 -> applySize(pendingScale - 0.05);
                case 1 -> applySize(pendingScale + 0.05);
                case 2 -> applySize(2);
                default -> onClose();
            }
            return true;
        }
        return false;
    }

    @Override
    protected boolean onMouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging >= 0) { setSlider(dragging, e.x()); return true; }
        return false;
    }

    @Override
    protected boolean onMouseReleased(MouseButtonEvent e) {
        if (dragging >= 0) {
            dragging = -1;
            // The GUI scale is applied on release, so the slider does not jump away under the mouse.
            cfg.uiSize = pendingScale;
            cfg.save();
            return true;
        }
        return false;
    }

    @Override
    public void onClose() {
        cfg.uiSize = pendingScale;
        cfg.save();
        minecraft.gui.setScreen(parent);
    }
}
