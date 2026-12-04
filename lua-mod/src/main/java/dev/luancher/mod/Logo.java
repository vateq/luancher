package dev.luancher.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * The Luancher logo (the same picture as in the launcher: a rounded tile with a grid, a planet with a crater and a
 * small moon) painted in the theme colour. It is drawn into a texture of exactly the pixel size it is shown at, with
 * smooth edges, and painted again when the theme colour or the size changes.
 */
final class Logo {
    private Logo() {}

    private static final int BG = 0x0E1117;
    private static final class Entry { Identifier tex; DynamicTexture dyn; int accent; }
    private static final java.util.Map<Integer, Entry> SIZES = new java.util.HashMap<>();

    /** The logo texture, px pixels square (each size is kept, so the watermark and a big ImageLabel do not fight). */
    static Identifier texture(int px) {
        px = Math.max(8, Math.min(256, px));
        Entry e = SIZES.get(px);
        if (e == null || e.accent != Ui.ACCENT) e = build(px, e);
        return e.tex;
    }

    private static Entry build(int px, Entry e) {
        NativeImage img = new NativeImage(px, px, true);
        int acc = Ui.ACCENT & 0xFFFFFF;
        int light = mix(acc, 0xFFFFFF, 0.18), dark = mix(acc, 0x000000, 0.45);
        int ss = 4;
        for (int py = 0; py < px; py++) {
            for (int pxx = 0; pxx < px; pxx++) {
                float a = 0, r = 0, g = 0, b = 0;
                for (int sy = 0; sy < ss; sy++) {
                    for (int sx = 0; sx < ss; sx++) {
                        float u = (pxx + (sx + 0.5f) / ss) * 64f / px, v = (py + (sy + 0.5f) / ss) * 64f / px;
                        int c = sample(u, v, acc, light, dark);
                        float ca = (c >>> 24) / 255f;
                        a += ca;
                        r += ((c >> 16) & 255) * ca;
                        g += ((c >> 8) & 255) * ca;
                        b += (c & 255) * ca;
                    }
                }
                int n = ss * ss;
                int argb = 0;
                if (a > 0) argb = ((int) (a / n * 255 + 0.5f) << 24) | ((int) (r / a) << 16) | ((int) (g / a) << 8) | (int) (b / a);
                img.setPixel(pxx, py, argb);
            }
        }
        if (e != null) {
            e.dyn.setPixels(img);   // same size, new theme colour
            e.dyn.upload();
        } else {
            e = new Entry();
            e.dyn = new DynamicTexture(() -> "luancher logo", img);
            e.tex = Identifier.fromNamespaceAndPath("luancher", "logo_" + px);
            Minecraft.getInstance().getTextureManager().register(e.tex, e.dyn);
            SIZES.put(px, e);
        }
        e.accent = Ui.ACCENT;
        return e;
    }

    /** The colour of the logo at (u, v) in its 64 x 64 drawing, 0 outside. */
    private static int sample(float u, float v, int acc, int light, int dark) {
        float tile = roundRect(u, v, 32, 30, 15);
        if (tile > 0) return 0;
        int c = 0xFF000000 | BG;
        // the grid: lines every 8 units
        float gx = u % 8, gy = v % 8;
        if (gx < 0.6f || gy < 0.6f) c = over(c, acc, 0.35f);
        // the rim
        float rim = Math.abs(roundRect(u, v, 32, 29.25f, 14.5f));
        if (rim < 0.75f) c = over(c, acc, 0.45f);
        // the planet with its gradient
        if (dist(u, v, 29, 35) <= 16.5f) {
            float t = Math.max(0, Math.min(1, ((u - 12.5f) + (v - 18.5f)) / 66f));
            c = 0xFF000000 | mix(light, dark, t);
        }
        if (dist(u, v, 36, 28) <= 4.6f) c = 0xFF000000 | BG;           // the crater
        if (dist(u, v, 49.5f, 14.5f) <= 5.2f) c = 0xFF000000 | acc;    // the moon
        return c;
    }

    /** Signed distance to a rounded square centred at (c, c) with half size h and corner radius r. */
    private static float roundRect(float u, float v, float c, float h, float r) {
        float qx = Math.abs(u - c) - (h - r), qy = Math.abs(v - c) - (h - r);
        float ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        return (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(qx, qy), 0) - r;
    }

    private static float dist(float u, float v, float x, float y) { return (float) Math.hypot(u - x, v - y); }

    private static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static int over(int base, int rgb, float alpha) { return 0xFF000000 | mix(base & 0xFFFFFF, rgb, alpha); }
}
