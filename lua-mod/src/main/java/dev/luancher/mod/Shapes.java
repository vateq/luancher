package dev.luancher.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Rounded rectangles, strokes and gradients for the Lua UI (UICorner, UIStroke, UIGradient).
 * Drawn in real screen pixels with anti-aliased edges, so corners are smooth at any UI size. Solid shapes use a cached
 * corner texture (4 corner pictures + a few rectangles); gradients are drawn row by row.
 */
final class Shapes {
    private Shapes() {}

    /**
     * Fills a rounded rectangle given in GUI units. colorB / vertical describe an optional gradient
     * (colorB == colorA means a solid fill). Returns false if the pose is rotated (caller falls back).
     */
    static boolean fill(GuiGraphicsExtractor g, double x, double y, double w, double h, double r, int colorA, int colorB, boolean vertical) {
        return ring(g, x, y, w, h, r, 0, colorA, colorB, vertical);
    }

    /** A stroke of the given thickness drawn outside the rectangle (like Roblox UIStroke). */
    static boolean stroke(GuiGraphicsExtractor g, double x, double y, double w, double h, double r, double thickness, int color) {
        return ring(g, x - thickness, y - thickness, w + 2 * thickness, h + 2 * thickness, r + thickness, thickness, color, color, true);
    }

    /** thickness 0 = filled shape, otherwise a ring of that thickness inside the given outer rectangle. */
    private static boolean ring(GuiGraphicsExtractor g, double x, double y, double w, double h, double r, double thickness,
                                int colorA, int colorB, boolean vertical) {
        var m = g.pose();
        if (Math.abs(m.m01()) > 1e-4 || Math.abs(m.m10()) > 1e-4) return false;
        if (w <= 0 || h <= 0) return true;
        double gui = Minecraft.getInstance().getWindow().getGuiScale();
        double sx = m.m00() * gui, sy = m.m11() * gui;
        double X0 = (m.m00() * x + m.m20()) * gui, Y0 = (m.m11() * y + m.m21()) * gui;
        double X1 = X0 + w * sx, Y1 = Y0 + h * sy;
        int screenH = (int) Math.ceil(g.guiHeight() * gui);
        double screenW = g.guiWidth() * gui;
        if (X1 <= 0 || Y1 <= 0 || Y0 >= screenH || X0 >= screenW) return true;
        double R = Math.max(0, Math.min(r * sy, Math.min(X1 - X0, Y1 - Y0) / 2));
        double T = thickness * sy;
        double iX0 = X0 + T, iY0 = Y0 + T, iX1 = X1 - T, iY1 = Y1 - T, iR = Math.max(0, R - T);
        boolean hollow = thickness > 0 && iX1 > iX0 && iY1 > iY0;
        boolean gradient = colorA != colorB;
        if (!gradient && R >= 1 && fast(g, X0, Y0, X1, Y1, R, hollow ? T : 0, colorA, gui)) return true;

        m.pushMatrix();
        try {
            m.identity();
            m.scale((float) (1 / gui), (float) (1 / gui));
            // Clip the scan loop itself, even when a Lua layout extends millions of pixels off screen.
            int rowA = Math.max(0, (int) Math.floor(Y0)), rowB = Math.min(screenH, (int) Math.ceil(Y1));
            int row = rowA;
            while (row < rowB) {
                double yc = row + 0.5;
                double cover = Math.min(1, Math.min(yc + 0.5 - Y0, Y1 - (yc - 0.5)));   // partial top/bottom rows
                if (cover <= 0) { row++; continue; }
                double inset = inset(yc, Y0, Y1, R);
                // Rows that look the same (straight sides, solid color, full cover) are merged into one fill.
                int run = 1;
                if (!gradient || !vertical) {
                    while (row + run < rowB - 1 && inset == 0 && cover >= 1 && inset(row + run + 0.5, Y0, Y1, R) == 0
                        && (!hollow || sameInner(row + 0.5, row + run + 0.5, iY0, iY1, iR))) run++;
                }
                int color = gradient && vertical ? lerp(colorA, colorB, (yc - Y0) / (Y1 - Y0)) : colorA;
                color = alpha(color, cover);
                double l = Math.max(0, X0 + inset), rr = Math.min(screenW, X1 - inset);
                if (hollow && yc > iY0 && yc < iY1) {
                    double ii = inset(yc, iY0, iY1, iR);
                    span(g, l, Math.min(rr, iX0 + ii), row, run, color, colorB, false, X0, X1);
                    span(g, Math.max(l, iX1 - ii), rr, row, run, color, colorB, false, X0, X1);
                } else {
                    span(g, l, rr, row, run, color, alpha(colorB, cover), gradient && !vertical, X0, X1);
                }
                row += run;
            }
        } finally { m.popMatrix(); }
        return true;
    }

    private static boolean sameInner(double a, double b, double iY0, double iY1, double iR) {
        boolean inA = a > iY0 && a < iY1, inB = b > iY0 && b < iY1;
        return inA == inB && inset(a, iY0, iY1, iR) == 0 && inset(b, iY0, iY1, iR) == 0;
    }

    /** How far the edge moves in at this row because of the rounded corner. */
    private static double inset(double yc, double Y0, double Y1, double R) {
        if (R <= 0) return 0;
        double dy = Math.max(Y0 + R - yc, yc - (Y1 - R));
        if (dy <= 0) return 0;
        if (dy >= R) return R;
        return R - Math.sqrt(R * R - dy * dy);
    }

    /** Fills [a, b) on `run` rows, with anti-aliased ends. Horizontal gradients are drawn in strips. */
    private static void span(GuiGraphicsExtractor g, double a, double b, int row, int run, int color, int colorB,
                             boolean hGradient, double X0, double X1) {
        if (b <= a) return;
        int ia = (int) Math.ceil(a), ib = (int) Math.floor(b);
        if (ib < ia) {                                   // less than one pixel wide
            g.fill((int) Math.floor(a), row, (int) Math.floor(a) + 1, row + run, alpha(color, b - a));
            return;
        }
        if (ia - a > 0.01) g.fill(ia - 1, row, ia, row + run, alpha(hGradient ? at(color, colorB, ia - 1, X0, X1) : color, ia - a));
        if (b - ib > 0.01) g.fill(ib, row, ib + 1, row + run, alpha(hGradient ? at(color, colorB, ib, X0, X1) : color, b - ib));
        if (!hGradient) {
            g.fill(ia, row, ib, row + run, color);
            return;
        }
        int strips = Math.max(1, Math.min(48, (ib - ia) / 3));
        for (int s = 0; s < strips; s++) {
            int x0 = ia + (ib - ia) * s / strips, x1 = ia + (ib - ia) * (s + 1) / strips;
            g.fill(x0, row, x1, row + run, at(color, colorB, (x0 + x1) / 2.0, X0, X1));
        }
    }

    private static int at(int a, int b, double x, double X0, double X1) {
        return lerp(a, b, (x - X0) / Math.max(1, X1 - X0));
    }

    static int lerp(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int r = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            int ca = (a >>> sh) & 0xFF, cb = (b >>> sh) & 0xFF;
            r |= ((int) Math.round(ca + (cb - ca) * t) & 0xFF) << sh;
        }
        return r;
    }

    private static int alpha(int argb, double k) {
        if (k >= 0.999) return argb;
        int a = (int) Math.round((argb >>> 24) * Math.max(0, k));
        return (a << 24) | (argb & 0xFFFFFF);
    }

    // ---------------------------------------------------------------- fast path: cached corner textures
    private static final Map<Long, Identifier> CORNERS = new HashMap<>();

    static void clearCache() {
        if (CORNERS.isEmpty()) return;
        var manager = Minecraft.getInstance().getTextureManager();
        for (Identifier id : CORNERS.values()) {
            try { manager.release(id); }
            catch (RuntimeException e) { LuaLog.warn("Luancher", "Corner release failed: " + e.getMessage()); }
        }
        CORNERS.clear();
    }

    /**
     * A solid rounded rectangle (t = 0) or ring (t = stroke thickness) from 4 corner pictures and up to 4 rectangles,
     * instead of one fill per pixel row. Coordinates are screen pixels. false = not possible here (use the row path).
     */
    private static boolean fast(GuiGraphicsExtractor g, double X0, double Y0, double X1, double Y1, double R, double t, int color, double gui) {
        int x0 = (int) Math.round(X0), y0 = (int) Math.round(Y0), x1 = (int) Math.round(X1), y1 = (int) Math.round(Y1);
        int w = x1 - x0, h = y1 - y0;
        int r = (int) Math.round(R);
        int ti = t > 0 ? Math.max(1, (int) Math.round(t)) : 0;
        if (w <= 0 || h <= 0) return true;
        r = Math.min(r, Math.min(w, h) / 2);
        if (r < 1 || r > 96 || (ti > 0 && ti >= r)) return false;
        Identifier tex = corner(r, ti);
        if (tex == null) return false;
        int size = 2 * r;
        var m = g.pose();
        m.pushMatrix();
        try {
            m.identity();
            m.scale((float) (1 / gui), (float) (1 / gui));
            // corners: the quadrants of a circle (or ring) picture
            g.blit(RenderPipelines.GUI_TEXTURED, tex, x0, y0, 0, 0, r, r, r, r, size, size, color);
            g.blit(RenderPipelines.GUI_TEXTURED, tex, x1 - r, y0, r, 0, r, r, r, r, size, size, color);
            g.blit(RenderPipelines.GUI_TEXTURED, tex, x0, y1 - r, 0, r, r, r, r, r, size, size, color);
            g.blit(RenderPipelines.GUI_TEXTURED, tex, x1 - r, y1 - r, r, r, r, r, r, r, size, size, color);
            if (ti == 0) {
                if (w > 2 * r) g.fill(x0 + r, y0, x1 - r, y0 + r, color);          // top band between the corners
                if (h > 2 * r) g.fill(x0, y0 + r, x1, y1 - r, color);              // middle, full width
                if (w > 2 * r) g.fill(x0 + r, y1 - r, x1 - r, y1, color);          // bottom band
            } else {
                if (w > 2 * r) {
                    g.fill(x0 + r, y0, x1 - r, y0 + ti, color);
                    g.fill(x0 + r, y1 - ti, x1 - r, y1, color);
                }
                if (h > 2 * r) {
                    g.fill(x0, y0 + r, x0 + ti, y1 - r, color);
                    g.fill(x1 - ti, y0 + r, x1, y1 - r, color);
                }
            }
        } finally { m.popMatrix(); }
        return true;
    }

    /** A white (2r x 2r) circle, or a ring of thickness t, with anti-aliased edges; made once per (r, t). */
    private static Identifier corner(int r, int t) {
        long key = ((long) r << 16) | t;
        Identifier id = CORNERS.get(key);
        if (id != null) return id;
        if (CORNERS.size() >= 128) return null;
        int size = 2 * r;
        NativeImage img = new NativeImage(size, size, true);
        int ss = 4;
        double outer = r, inner = t > 0 ? r - t : -1;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int hits = 0;
                for (int sy = 0; sy < ss; sy++) {
                    for (int sx = 0; sx < ss; sx++) {
                        double dx = px + (sx + 0.5) / ss - r, dy = py + (sy + 0.5) / ss - r;
                        double d = Math.sqrt(dx * dx + dy * dy);
                        if (d <= outer && d >= inner) hits++;
                    }
                }
                int a = (int) Math.round(hits * 255.0 / (ss * ss));
                img.setPixel(px, py, (a << 24) | 0xFFFFFF);
            }
        }
        try {
            DynamicTexture dyn = new DynamicTexture(() -> "luancher corner " + r + "/" + t, img);
            id = Identifier.fromNamespaceAndPath("luancher", "corner_" + r + "_" + t);
            Minecraft.getInstance().getTextureManager().register(id, dyn);
        } catch (Throwable e) {
            img.close();
            return null;
        }
        CORNERS.put(key, id);
        return id;
    }
}
