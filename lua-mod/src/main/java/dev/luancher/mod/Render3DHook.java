package dev.luancher.mod;

/** Public entry for LevelRendererMixin (Render3D itself is package-private). */
public final class Render3DHook {
    private Render3DHook() {}

    public static boolean active() {
        return !Render3D.SHAPES.isEmpty() || !Billboards.TAGS.isEmpty() || !Hitboxes.VISIBLE.isEmpty()
            || !WorldEdits.BLOCK_HIGHLIGHTS.isEmpty() || !WorldEdits.ENTITY_HIGHLIGHTS.isEmpty();
    }

    public static void frame() { Render3D.drawFrame(); }
}
