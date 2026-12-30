package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/**
 * Typing a name right in the file tree, like VS Code: a new file or folder appears as a row with an empty name box
 * (its icon follows the extension you type), and Rename turns the row itself into a box. Enter makes it, Esc cancels.
 */
final class NameEdit {
    enum Kind { NEW_FILE, NEW_FOLDER, RENAME }
    enum Result { NONE, OK, CANCEL }

    final Kind kind;
    final String folder;      // where a new entry goes ("" = scripts)
    final String renaming;    // RENAME: the entry's path
    final boolean folderEntry;
    String text;
    private int cursor, anchor;
    private long blinkFrom = System.currentTimeMillis();
    private int fieldX, fieldW;

    NameEdit(Kind kind, String folder, String renaming) {
        this.kind = kind;
        this.folder = folder;
        this.renaming = renaming;
        if (kind == Kind.RENAME) {
            folderEntry = java.nio.file.Files.isDirectory(ScriptManager.resolveSafe(renaming), java.nio.file.LinkOption.NOFOLLOW_LINKS);
            text = renaming.substring(renaming.lastIndexOf('/') + 1);
            anchor = 0;
            cursor = folderEntry ? text.length() : ScriptKinds.base(text).length();   // the name without its extension
            if (cursor == 0) cursor = text.length();
        } else {
            folderEntry = kind == Kind.NEW_FOLDER;
            text = "";
        }
    }

    /** The icon tag for the row: what the typed name will be (a name without an extension becomes .lua). */
    String tag() {
        if (folderEntry) return "folder";
        String t = ScriptKinds.tag(text.trim());
        return t.isEmpty() ? "lua" : t;
    }

    /** A name without a script extension gets .lua. */
    private static String withExt(String name) {
        return ScriptKinds.kind(name) == ScriptKinds.NONE ? name + ".lua" : name;
    }

    private static String join(String folder, String name) { return folder.isEmpty() ? name : folder + "/" + name; }

    /** The path Enter makes, or throws with the reason it cannot. */
    String target() {
        String name = ScriptManager.cleanPath(text);
        return switch (kind) {
            case NEW_FILE -> ScriptManager.uniqueName(join(folder, withExt(name)));
            case NEW_FOLDER -> ScriptManager.uniqueName(join(folder, name));
            case RENAME -> {
                String parent = renaming.lastIndexOf('/') < 0 ? "" : renaming.substring(0, renaming.lastIndexOf('/'));
                String to = join(parent, folderEntry ? name : withExt(name));
                yield to.equals(renaming) ? to : ScriptManager.uniqueName(to);
            }
        };
    }

    /** A first run prints visible output even in the main menu. Keep autorun files inert. */
    static String content(String rel) {
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        String example = rel.startsWith("autorun/") ? "\n" : "print(\"Hello from Luancher!\")\n";
        return switch (ScriptKinds.kind(name)) {
            case ScriptKinds.BLOCKS -> BlockEditor.emptyFile(name);
            case ScriptKinds.PYTHON -> "# " + name + "\n" + (rel.startsWith("libraries/") ? "\n" : example);
            default -> rel.startsWith("libraries/")
                ? "-- " + name + ": use it with  local " + moduleVar(name) + " = require(\"" + ScriptKinds.base(name) + "\")\n"
                    + "local M = {}\n\nfunction M.hello(who)\n  print(\"Hello, \" .. tostring(who))\nend\n\nreturn M\n"
                : "-- " + name + "\n" + example;
        };
    }

    private static String moduleVar(String name) {
        String b = ScriptKinds.base(name).replaceAll("[^A-Za-z0-9_]", "");
        if (b.isEmpty() || Character.isDigit(b.charAt(0))) return "M";
        return Character.toUpperCase(b.charAt(0)) + b.substring(1);
    }

    /** A short warning or error under the row, or null when the name is fine. Error = red, otherwise yellow. */
    String problem() {
        if (text.trim().isEmpty()) return kind == Kind.RENAME ? "Type a name" : null;
        try {
            String to = target();
            String typed = kind == Kind.NEW_FILE ? join(folder, withExt(ScriptManager.cleanPath(text))) : null;
            if (typed != null && !typed.equals(to)) return "Taken: it becomes " + to.substring(to.lastIndexOf('/') + 1);
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    boolean isError() {
        if (text.trim().isEmpty()) return kind == Kind.RENAME;
        try { target(); return false; } catch (IllegalArgumentException e) { return true; }
    }

    // ------------------------------------------------------------------ drawing

    /** The name box from x to x + w on a tree row at y. */
    void render(GuiGraphicsExtractor g, Font font, int x, int y, int w, int rowH) {
        fieldX = x; fieldW = w;
        boolean bad = isError();
        g.fill(x, y, x + w, y + rowH, 0xFF10131A);
        g.outline(x, y, w, rowH, bad ? Ui.DANGER : Ui.ACCENT);
        int tx = x + 2, ty = y + 2;
        // keep the cursor visible in a long name
        int shift = Math.max(0, Ui.width(font, text.substring(0, cursor)) - (w - 8));
        g.enableScissor(x + 1, y, x + w - 1, y + rowH);
        try {
            int a = Math.min(anchor, cursor), b = Math.max(anchor, cursor);
            if (a != b) g.fill(tx - shift + Ui.width(font, text.substring(0, a)), y + 1, tx - shift + Ui.width(font, text.substring(0, b)), y + rowH - 1, 0x995B8CFF);
            Ui.text(g, font, text, tx - shift, ty, Ui.TEXT);
            if (text.isEmpty()) Ui.text(g, font, folderEntry ? "folder name" : "name.lua, .py, .mblock...", tx, ty, 0xFF5C6880);
            if ((System.currentTimeMillis() - blinkFrom) % 1000 < 550) {
                int cx = tx - shift + Ui.width(font, text.substring(0, cursor));
                g.fill(cx, y + 2, cx + 1, y + rowH - 2, Ui.TEXT);
            }
        } finally { g.disableScissor(); }
    }

    /** Puts the cursor where the box was clicked. */
    void click(double mx) {
        Font font = Minecraft.getInstance().font;
        int shift = Math.max(0, Ui.width(font, text.substring(0, cursor)) - (fieldW - 8));
        int px = (int) mx - fieldX + shift, best = 0;
        for (int i = 0; i < text.length();) {
            i = text.offsetByCodePoints(i, 1);
            if (Ui.width(font, text.substring(0, i)) > px) break;
            best = i;
        }
        cursor = anchor = best;
        blinkFrom = System.currentTimeMillis();
    }

    boolean inside(double mx) { return mx >= fieldX && mx < fieldX + fieldW; }

    // ------------------------------------------------------------------ keys

    Result keyPressed(KeyEvent e) {
        int key = e.key();
        boolean ctrl = e.hasControlDown(), shift = e.hasShiftDown();
        Minecraft mc = Minecraft.getInstance();
        blinkFrom = System.currentTimeMillis();
        switch (key) {
            case InputConstants.KEY_ESCAPE -> { return Result.CANCEL; }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { return Result.OK; }
            case InputConstants.KEY_LEFT -> move(ctrl ? wordLeft() : cursor == 0 ? 0 : text.offsetByCodePoints(cursor, -1), shift, -1);
            case InputConstants.KEY_RIGHT -> move(ctrl ? wordRight() : cursor == text.length() ? cursor : text.offsetByCodePoints(cursor, 1), shift, 1);
            case InputConstants.KEY_HOME -> move(0, shift, 0);
            case InputConstants.KEY_END -> move(text.length(), shift, 0);
            case InputConstants.KEY_BACKSPACE -> {
                if (hasSel()) deleteSel();
                else if (cursor > 0) { int from = ctrl ? wordLeft() : text.offsetByCodePoints(cursor, -1); text = text.substring(0, from) + text.substring(cursor); cursor = anchor = from; }
            }
            case InputConstants.KEY_DELETE -> {
                if (hasSel()) deleteSel();
                else if (cursor < text.length()) { int to = ctrl ? wordRight() : text.offsetByCodePoints(cursor, 1); text = text.substring(0, cursor) + text.substring(to); }
            }
            case InputConstants.KEY_A -> { if (ctrl) { anchor = 0; cursor = text.length(); } }
            case InputConstants.KEY_C -> { if (ctrl && hasSel()) mc.keyboardHandler.setClipboard(selText()); }
            case InputConstants.KEY_X -> { if (ctrl && hasSel()) { mc.keyboardHandler.setClipboard(selText()); deleteSel(); } }
            case InputConstants.KEY_V -> { if (ctrl) insert(mc.keyboardHandler.getClipboard().replaceAll("[\\r\\n\\t]", "")); }
            default -> { }
        }
        return Result.NONE;
    }

    void charTyped(String s) {
        insert(s);
        blinkFrom = System.currentTimeMillis();
    }

    private void insert(String s) {
        if (hasSel()) deleteSel();
        s = TextLayout.limit(s, 120 - text.length());
        text = text.substring(0, cursor) + s + text.substring(cursor);
        cursor += s.length();
        anchor = cursor;
    }

    private boolean hasSel() { return anchor != cursor; }

    private String selText() { return text.substring(Math.min(anchor, cursor), Math.max(anchor, cursor)); }

    private void deleteSel() {
        int a = Math.min(anchor, cursor), b = Math.max(anchor, cursor);
        text = text.substring(0, a) + text.substring(b);
        cursor = anchor = a;
    }

    private void move(int to, boolean shift, int dir) {
        if (!shift && hasSel() && dir != 0) {
            cursor = anchor = dir < 0 ? Math.min(anchor, cursor) : Math.max(anchor, cursor);
            return;
        }
        cursor = to;
        if (!shift) anchor = to;
    }

    private static boolean wordChar(char c) { return Character.isLetterOrDigit(c) || c == '_'; }

    private int wordLeft() {
        int i = cursor;
        while (i > 0 && !wordChar(text.charAt(i - 1))) i--;
        while (i > 0 && wordChar(text.charAt(i - 1))) i--;
        return i;
    }

    private int wordRight() {
        int i = cursor;
        while (i < text.length() && !wordChar(text.charAt(i))) i++;
        while (i < text.length() && wordChar(text.charAt(i))) i++;
        return i;
    }
}
