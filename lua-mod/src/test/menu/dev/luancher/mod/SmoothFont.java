package dev.luancher.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;

final class SmoothFont {
    static final class Face {}
    static final Face SANS = new Face(), MONO = new Face();
    static boolean enabled() { return true; }
    static float width(Face face, String s) { return s.codePointCount(0, s.length()) * 5; }
    static boolean draw(GuiGraphicsExtractor g, Face face, String s, float x, float y, int color, boolean shadow) {
        g.text(null, s, (int) x, (int) y, color, shadow);
        return true;
    }
}
