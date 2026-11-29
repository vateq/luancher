package dev.luancher.mod;

/** Public entry for LevelRendererMixin (Render3D itself is package-private). */
public final class Render3DHook {
    private Render3DHook() {}

    public static void frame() { Render3D.drawFrame(); }
}
