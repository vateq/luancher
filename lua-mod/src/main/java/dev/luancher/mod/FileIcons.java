package dev.luancher.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small 8 x 8 pixel icons for the file tree: Lua, Python, blocks and folders. */
final class FileIcons {
    private FileIcons() {}

    /** tag: "lua", "py", "blk", "folder", "folder-open" (from ScriptKinds.tag / NameEdit.tag). */
    static void draw(GuiGraphicsExtractor g, String tag, int x, int y) {
        switch (tag) {
            case "py" -> python(g, x, y);
            case "blk" -> blocks(g, x, y);
            case "folder" -> folder(g, x, y, false);
            case "folder-open" -> folder(g, x, y, true);
            default -> lua(g, x, y);
        }
    }

    /** Lua: a blue planet with its small moon. */
    private static void lua(GuiGraphicsExtractor g, int x, int y) {
        int c = 0xFF2F6BFF;
        g.fill(x + 2, y + 1, x + 6, y + 8, c);
        g.fill(x + 1, y + 2, x + 7, y + 7, c);
        g.fill(x + 4, y + 2, x + 6, y + 4, 0xFFFFFFFF);    // the hole
        g.fill(x + 6, y, x + 8, y + 2, 0xFF9DB8FF);        // the moon
    }

    /** Python: the blue and the yellow snake halves. */
    private static void python(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x + 1, y, x + 5, y + 4, 0xFF3B77A8);
        g.fill(x, y + 2, x + 2, y + 5, 0xFF3B77A8);
        g.fill(x + 2, y + 1, x + 3, y + 2, 0xFFFFFFFF);
        g.fill(x + 3, y + 4, x + 7, y + 8, 0xFFFFD43B);
        g.fill(x + 6, y + 3, x + 8, y + 6, 0xFFFFD43B);
        g.fill(x + 5, y + 6, x + 6, y + 7, 0xFF6B5300);
    }

    /** Blocks: an orange puzzle piece. */
    private static void blocks(GuiGraphicsExtractor g, int x, int y) {
        int c = 0xFFFF9F1C, d = 0xFFC46F00;
        g.fill(x, y + 2, x + 7, y + 8, c);
        g.fill(x + 2, y, x + 5, y + 2, c);           // tab on top
        g.fill(x + 7, y + 4, x + 8, y + 6, c);       // tab on the right
        g.fill(x, y + 7, x + 7, y + 8, d);
    }

    private static void folder(GuiGraphicsExtractor g, int x, int y, boolean open) {
        int c = 0xFFE6C07B, d = 0xFFB8904A;
        g.fill(x, y + 1, x + 4, y + 2, d);
        g.fill(x, y + 2, x + 8, y + 7, open ? d : c);
        if (open) g.fill(x + 1, y + 4, x + 8, y + 7, c);
    }
}
