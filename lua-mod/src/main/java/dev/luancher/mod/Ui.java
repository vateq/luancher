package dev.luancher.mod;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small immediate-mode drawing helpers shared by the Luancher screens. Colors are ARGB. */
final class Ui {
    private Ui() {}

    static final int BG = 0xE6141821;
    static final int PANEL = 0xF01A1F2B;
    static final int PANEL_2 = 0xF0232A3A;
    static final int BORDER = 0xFF2E3648;
    static final int TEXT = 0xFFE8EBF2;
    static final int MUTED = 0xFF8B93A7;
    /** The theme colour: the launcher's theme (config/luancher-client.json "accent"), green by default. */
    static int ACCENT = accentFromConfig();
    static int ACCENT_DARK = darker(ACCENT);

    private static int accentFromConfig() {
        try {
            String a = ClientConfig.get().accent;
            if (a != null && a.matches("#?[0-9a-fA-F]{6}")) return 0xFF000000 | Integer.parseInt(a.replace("#", ""), 16);
        } catch (Exception ignored) { }
        return 0xFF3DDC84;
    }

    /** Changes the theme colour at once (the launcher sends it when you pick another theme) and saves it. */
    static void setAccent(int rgb, boolean save) {
        ACCENT = 0xFF000000 | (rgb & 0xFFFFFF);
        ACCENT_DARK = darker(ACCENT);
        if (save) {
            ClientConfig.get().accent = String.format("#%06X", rgb & 0xFFFFFF);
            ClientConfig.get().save();
        }
    }

    private static int darker(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return 0xFF000000 | (r * 5 / 10) << 16 | (g * 5 / 10) << 8 | (b * 5 / 10);
    }
    static final int BLUE = 0xFF5B8CFF;
    static final int WARN = 0xFFF5B74A;
    static final int DANGER = 0xFFFF5D6C;
    static final int HOVER = 0xFF2B3346;

    static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill) {
        g.fill(x, y, x + w, y + h, fill);
        g.outline(x, y, w, h, BORDER);
    }

    static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color) {
        sharp(g, font, s, x, y, color, false);
    }

    static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color, boolean shadow) {
        sharp(g, font, s, x, y, color, shadow);
    }

    /**
     * Draws UI text. With the smooth font (default) the text is a real vector font rasterized at the exact screen
     * size, so it is sharp at any UI size. With the Minecraft font the line start is snapped to a whole screen pixel.
     */
    static void sharp(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color, boolean shadow) {
        if (SmoothFont.enabled() && SmoothFont.draw(g, SmoothFont.SANS, s, x, y, color, shadow)) return;
        boolean pushed = pushSnap(g, x, y);
        g.text(font, s, x, y, color, shadow);
        if (pushed) g.pose().popMatrix();
    }

    /** Monospace text for the code editor. */
    static void code(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color) {
        if (SmoothFont.enabled() && SmoothFont.draw(g, SmoothFont.MONO, s, x, y, color, false)) return;
        sharp(g, font, s, x, y, color, false);
    }

    static float codeWidth(Font font, String s) {
        return SmoothFont.enabled() ? SmoothFont.width(SmoothFont.MONO, s) : font.width(s);
    }

    /** Text width in GUI units (rounded up). */
    static int width(Font font, String s) {
        return SmoothFont.enabled() ? (int) Math.ceil(SmoothFont.width(SmoothFont.SANS, s)) : font.width(s);
    }

    static float widthF(Font font, String s) {
        return SmoothFont.enabled() ? SmoothFont.width(SmoothFont.SANS, s) : font.width(s);
    }

    /** Word wrap to lines no wider than maxW (long words are broken). § codes take no space. */
    static java.util.List<String> wrap(Font font, String s, int maxW) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String para : s.split("\n", -1)) {
            if (widthF(font, para) <= maxW) { out.add(para); continue; }
            StringBuilder line = new StringBuilder();
            int i = 0;
            while (i < para.length()) {
                int j = i;
                while (j < para.length() && para.charAt(j) != ' ') j++;
                String word = para.substring(i, j);
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (widthF(font, candidate) <= maxW) {
                    line.setLength(0);
                    line.append(candidate);
                } else {
                    if (line.length() > 0) { out.add(line.toString()); line.setLength(0); }
                    while (widthF(font, word) > maxW && word.length() > 1) {
                        int k = word.length() - 1;
                        while (k > 1 && widthF(font, word.substring(0, k)) > maxW) k--;
                        out.add(word.substring(0, k));
                        word = word.substring(k);
                    }
                    line.append(word);
                }
                i = j + 1;
            }
            out.add(line.toString());
        }
        return out;
    }

    private static boolean pushSnap(GuiGraphicsExtractor g, int x, int y) {
        var m = g.pose();
        double gui = net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale();
        double px = (m.m00() * x + m.m20()) * gui, py = (m.m11() * y + m.m21()) * gui;
        float dx = (float) ((Math.round(px) - px) / gui / m.m00()), dy = (float) ((Math.round(py) - py) / gui / m.m11());
        if (Math.abs(dx) < 1e-4 && Math.abs(dy) < 1e-4) return false;
        m.pushMatrix();
        m.translate(dx, dy);
        return true;
    }

    static String fit(Font font, String s, int width) {
        if (widthF(font, s) <= width) return s;
        String dots = "…";
        float w = width - widthF(font, dots);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (widthF(font, out.toString() + s.charAt(i)) > w) break;
            out.append(s.charAt(i));
        }
        return out + dots;
    }

    /** Flat button. Returns nothing; hit-testing is done by the caller with {@link #inside}. */
    static void button(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label, boolean hover, int accent) {
        int fill = accent != 0 ? (hover ? brighten(accent) : accent) : (hover ? HOVER : PANEL_2);
        g.fill(x, y, x + w, y + h, fill);
        g.outline(x, y, w, h, accent != 0 ? accent : BORDER);
        int color = accent == ACCENT ? 0xFF062411 : TEXT;
        String s = fit(font, label, w - 6);
        sharp(g, font, s, x + (w - width(font, s)) / 2, y + (h - 8) / 2, color, false);
    }

    static void toggle(GuiGraphicsExtractor g, int x, int y, boolean on) {
        g.fill(x, y, x + 18, y + 10, on ? ACCENT_DARK : 0xFF3A4256);
        g.outline(x, y, 18, 10, on ? ACCENT : BORDER);
        int knob = on ? x + 10 : x + 2;
        g.fill(knob, y + 2, knob + 6, y + 8, on ? ACCENT : MUTED);
    }

    static void dot(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x, y, x + 5, y + 5, color);
    }

    static int brighten(int argb) {
        int a = argb >>> 24, r = (argb >> 16) & 0xFF, gr = (argb >> 8) & 0xFF, b = argb & 0xFF;
        r = Math.min(255, r + 25);
        gr = Math.min(255, gr + 25);
        b = Math.min(255, b + 25);
        return (a << 24) | (r << 16) | (gr << 8) | b;
    }

    /**
     * Minecraft 26.3 numbers mouse buttons like SDL: 1 = left, 2 = middle, 3 = right.
     * Lua uses Roblox numbering: 1 = left (MouseButton1), 2 = right (MouseButton2), 3 = middle.
     */
    static int luaButton(net.minecraft.client.input.MouseButtonEvent e) {
        return switch (e.button()) {
            case com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT -> 1;
            case com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT -> 2;
            case com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE -> 3;
            default -> e.button();
        };
    }

    static boolean isLeft(net.minecraft.client.input.MouseButtonEvent e) {
        return e.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
    }
}
