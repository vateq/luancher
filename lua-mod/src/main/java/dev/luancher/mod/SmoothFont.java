package dev.luancher.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * Smooth text renderer for the Luancher screens and the Lua UI.
 *
 * <p>Minecraft's font is a bitmap font: one font pixel must cover a whole number of screen pixels, so it only looks
 * right at UI sizes 1, 2, 3, 4. This renderer rasterizes a real vector font (Segoe UI / Consolas, with fallbacks)
 * with Java2D at the exact number of screen pixels the text covers, packs the glyphs in a texture atlas, and draws
 * every glyph on whole screen pixels. Text is therefore sharp at any UI size (1.25, 1.5, 1.75 ...) and any
 * TextSize.</p>
 *
 * <p>Sizes are in GUI units: a line is {@link #LINE} units tall like Minecraft's font (9), the baseline is 7 units
 * below the top. Widths are linear in the size, so layout never depends on the screen scale.</p>
 */
final class SmoothFont {
    private SmoothFont() {}

    static final float EM = 9.5f;        // font size in GUI units
    static final float BASELINE = 7.1f;  // baseline below the top of the line
    static final int LINE = 9;
    private static final float REF = 64f;

    static final Face SANS = new Face("sans", new String[] {"Segoe UI", "Inter", "Noto Sans", "DejaVu Sans", "Arial", "SansSerif"});
    static final Face MONO = new Face("mono", new String[] {"Cascadia Mono", "Consolas", "JetBrains Mono", "DejaVu Sans Mono", "Courier New", "Monospaced"});

    static boolean enabled() {
        return ClientConfig.get().smoothFont;
    }

    /** Width in GUI units, ignoring § color codes. */
    static float width(Face f, String s) {
        float w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) { i++; continue; }
            w += f.advance(c);
        }
        return w * (EM / REF);
    }

    /**
     * Draws text with its top-left at (x, y) in the current pose. Handles § color codes (Minecraft style).
     * Returns false when the pose is rotated or skewed, so the caller can fall back to the vanilla font.
     */
    static boolean draw(GuiGraphicsExtractor g, Face f, String s, float x, float y, int color, boolean shadow) {
        var m = g.pose();
        if (Math.abs(m.m01()) > 1e-4 || Math.abs(m.m10()) > 1e-4) return false;
        double gui = Minecraft.getInstance().getWindow().getGuiScale();
        double sx = m.m00() * gui, sy = m.m11() * gui;     // screen pixels per unit
        if (sx <= 0.05 || sy <= 0.05) return true;
        double px = EM * sy;                                // font size in screen pixels
        int sizeQ = (int) Math.round(px * 4);              // glyph cache in quarter pixels
        if (sizeQ < 8) return true;
        double ox = (m.m00() * x + m.m20()) * gui;
        double baseY = Math.round((m.m11() * (y + BASELINE) + m.m21()) * gui);
        double unitToPx = (EM / REF) * sx;

        m.pushMatrix();
        try {
            m.identity();
            m.scale((float) (1 / gui), (float) (1 / gui));
            int shadowOff = Math.max(1, (int) Math.round(sy * 0.6));
            if (shadow) run(g, f, s, ox + shadowOff, baseY + shadowOff, unitToPx, sizeQ, shade(color), true);
            run(g, f, s, ox, baseY, unitToPx, sizeQ, color, false);
        } finally { m.popMatrix(); }
        return true;
    }

    private static void run(GuiGraphicsExtractor g, Face f, String s, double ox, double baseY, double unitToPx, int sizeQ, int color, boolean isShadow) {
        double pen = 0;
        int cur = color;
        Atlas a = f.atlas();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) {
                int code = Character.toLowerCase(s.charAt(++i));
                int rgb = codeColor(code);
                if (rgb >= 0) cur = (color & 0xFF000000) | rgb;
                else if (code == 'r') cur = color;
                if (isShadow) cur = shade(cur);
                continue;
            }
            if (c != ' ') {
                Glyph gl = a.glyph(f, c, sizeQ);
                if (gl != null && gl.w > 0) {
                    int gx = (int) Math.round(ox + pen) + gl.left;
                    int gy = (int) baseY + gl.top;
                    g.blit(RenderPipelines.GUI_TEXTURED, a.id, gx, gy, gl.u, gl.v, gl.w, gl.h, Atlas.SIZE, Atlas.SIZE, cur);
                }
            }
            pen += f.advance(c) * unitToPx;
        }
        a.flush();
    }

    private static int shade(int argb) {
        int a = argb >>> 24, r = (argb >> 16) & 0xFF, gg = (argb >> 8) & 0xFF, b = argb & 0xFF;
        return (a << 24) | ((r / 4) << 16) | ((gg / 4) << 8) | (b / 4);
    }

    private static int codeColor(int code) {
        return switch (code) {
            case '0' -> 0x000000; case '1' -> 0x0000AA; case '2' -> 0x00AA00; case '3' -> 0x00AAAA;
            case '4' -> 0xAA0000; case '5' -> 0xAA00AA; case '6' -> 0xFFAA00; case '7' -> 0xAAAAAA;
            case '8' -> 0x555555; case '9' -> 0x5555FF; case 'a' -> 0x55FF55; case 'b' -> 0x55FFFF;
            case 'c' -> 0xFF5555; case 'd' -> 0xFF55FF; case 'e' -> 0xFFFF55; case 'f' -> 0xFFFFFF;
            default -> -1;
        };
    }

    // ------------------------------------------------------------------ faces and atlas

    static final class Face {
        final String key;
        private final String[] names;
        private Font base;
        private final float[] adv = new float[65536];
        private final boolean[] known = new boolean[65536];
        private Atlas atlas;
        private final FontRenderContext frc = new FontRenderContext(null, true, true);

        Face(String key, String[] names) {
            this.key = key;
            this.names = names;
        }

        synchronized Font base() {
            if (base == null) {
                java.util.Set<String> have = new java.util.HashSet<>();
                ClientFeature.FONT_DISCOVERY.run(() -> {
                    for (String n : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) have.add(n);
                });
                String pick = names[names.length - 1];
                for (String n : names) if (have.contains(n)) { pick = n; break; }
                base = new Font(pick, Font.PLAIN, 1);
            }
            return base;
        }

        private Font[] fallbacks;

        /** The font that has this character: the main one, else a symbol font, else the main one (shows '?'). */
        synchronized Font fontFor(char c) {
            Font b = base();
            if (b.canDisplay(c)) return b;
            if (fallbacks == null) {
                java.util.List<Font> list = new java.util.ArrayList<>();
                for (String n : new String[] {"Segoe UI Symbol", "Segoe UI Emoji", "Arial Unicode MS", "DejaVu Sans", "Noto Sans Symbols", "Dialog"})
                    list.add(new Font(n, Font.PLAIN, 1));
                fallbacks = list.toArray(new Font[0]);
            }
            for (Font f : fallbacks) if (f.canDisplay(c)) return f;
            return b;
        }

        /** Advance of a character at the reference size (pixels at 64 px). */
        synchronized float advance(char c) {
            if (!known[c]) {
                Font f = fontFor(c).deriveFont(REF);
                char draw = f.canDisplay(c) ? c : '?';
                adv[c] = (float) f.createGlyphVector(frc, new char[] {draw}).getGlyphMetrics(0).getAdvanceX();
                known[c] = true;
            }
            return adv[c];
        }

        Atlas atlas() {
            if (atlas == null) atlas = new Atlas(key);
            return atlas;
        }
    }

    record Glyph(int u, int v, int w, int h, int left, int top) {}

    static final class Atlas {
        static final int SIZE = 1024;
        final Identifier id;
        private final NativeImage img;
        private final DynamicTexture tex;
        private final Map<Long, Glyph> glyphs = new HashMap<>();
        private int penX = 1, penY = 1, rowH = 0;
        private boolean dirty;

        Atlas(String key) {
            id = Identifier.fromNamespaceAndPath("luancher", "smooth_font/" + key);
            img = new NativeImage(SIZE, SIZE, true);
            tex = new DynamicTexture(() -> "luancher smooth font " + key, img);
            Minecraft.getInstance().getTextureManager().register(id, tex);
        }

        Glyph glyph(Face f, char c, int sizeQ) {
            long k = ((long) sizeQ << 16) | c;
            Glyph gl = glyphs.get(k);
            if (gl != null) return gl;
            gl = raster(f, c, sizeQ / 4f);
            glyphs.put(k, gl);
            return gl;
        }

        private Glyph raster(Face face, char c, float px) {
            Font f = face.fontFor(c).deriveFont(px);
            char draw = f.canDisplay(c) ? c : '?';
            GlyphVector gv = f.createGlyphVector(face.frc, new char[] {draw});
            java.awt.Rectangle r = gv.getPixelBounds(face.frc, 0, 0);
            if (r.width <= 0 || r.height <= 0) return new Glyph(0, 0, 0, 0, 0, 0);
            int w = r.width + 2, h = r.height + 2;
            if (w > 200 || h > 200) return new Glyph(0, 0, 0, 0, 0, 0);
            if (penX + w + 1 > SIZE) { penX = 1; penY += rowH + 1; rowH = 0; }
            if (penY + h + 1 > SIZE) {        // atlas full: start over (old glyphs are rebuilt when needed)
                glyphs.clear();
                img.fillRect(0, 0, SIZE, SIZE, 0);
                penX = 1; penY = 1; rowH = 0;
            }
            BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = bi.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.setColor(java.awt.Color.WHITE);
            g2.drawGlyphVector(gv, 1 - r.x, 1 - r.y);
            g2.dispose();
            for (int yy = 0; yy < h; yy++)
                for (int xx = 0; xx < w; xx++) {
                    int alpha = bi.getRGB(xx, yy) >>> 24;
                    img.setPixel(penX + xx, penY + yy, (alpha << 24) | 0xFFFFFF);
                }
            Glyph gl = new Glyph(penX, penY, w, h, r.x - 1, r.y - 1);
            penX += w + 1;
            rowH = Math.max(rowH, h);
            dirty = true;
            return gl;
        }

        void flush() {
            if (dirty) {
                tex.upload();
                dirty = false;
            }
        }
    }

    /** Clears every cached glyph (used when the font setting changes). */
    static void reset() {
        for (Face f : new Face[] {SANS, MONO}) {
            if (f.atlas != null) {
                f.atlas.glyphs.clear();
                f.atlas.img.fillRect(0, 0, Atlas.SIZE, Atlas.SIZE, 0);
                f.atlas.penX = 1; f.atlas.penY = 1; f.atlas.rowH = 0;
                f.atlas.dirty = true;
            }
        }
    }
}
