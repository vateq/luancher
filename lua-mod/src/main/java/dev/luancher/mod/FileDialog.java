package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The "new script / new folder / rename" dialog of the Right Shift workspace: a window in the middle of the screen with
 * a real text field (cursor, selection, Ctrl+A / C / V / X, Ctrl+Backspace), the language, the folder and a starting
 * template, and a live preview of the path that will be made (or why it cannot).
 */
final class FileDialog {
    enum Kind { NEW_FILE, NEW_FOLDER, RENAME }

    record Template(String name, String about, String lua, String python) {}

    static final List<Template> TEMPLATES = List.of(
        new Template("Empty", "Just a comment with the name", "-- %s\n\n", "# %s\n\n"),
        new Template("Toggle on a key", "G turns a feature on and off", null, null),
        new Template("Every tick", "Code that runs 20 times a second",
            "-- %s\nlocal ps = Services.PlayerService\n\nServices.RunService.Heartbeat:Connect(function()\n  if not ps.InGame() then return end\n  -- runs every tick\nend)\n",
            "# %s\nps = Services.PlayerService\n\ndef on_tick():\n    if not ps.InGame():\n        return\n    # runs every tick\n\nServices.RunService.Heartbeat.Connect(on_tick)\n"),
        new Template("Chat command", "Type /hello in the chat",
            "-- %s\nlocal chat = Services.ChatService\n\nchat.CreateCommand(\"hello\", function(args)\n  chat.Show(\"Hello, \" .. (args[1] or \"world\") .. \"!\")\nend, \"Says hello\")\n",
            null),
        new Template("Window", "A small window with a button",
            "-- %s\nlocal Create = Services.InstanceService.Create\n\nlocal gui = Create(\"LocalGui\")\nlocal frame = Create(\"Frame\", gui)\nframe.Size = UDim2.fromOffset(160, 70)\nframe.Position = UDim2.new(0, 20, 0, 30)\nframe.Draggable = true\nCreate(\"Corner\", frame).CornerRadius = UDim.new(0, 8)\nlocal pad = Create(\"Padding\", frame)\npad.PaddingLeft, pad.PaddingTop = UDim.new(0, 6), UDim.new(0, 6)\nCreate(\"ListLayout\", frame).Padding = UDim.new(0, 4)\n\nlocal title = Create(\"TextLabel\", frame)\ntitle.Size = UDim2.new(1, -12, 0, 14)\ntitle.Text = \"My window\"\n\nlocal button = Create(\"TextButton\", frame)\nbutton.Size = UDim2.new(1, -12, 0, 18)\nbutton.Text = \"Click me\"\nlocal clicks = 0\nbutton.MouseButton1Click:Connect(function()\n  clicks = clicks + 1\n  button.Text = \"Clicked \" .. clicks .. \"x\"\nend)\n",
            null),
        new Template("Events", "React to hits and broken blocks",
            "-- %s\nlocal E = Services.EventService\n\nE.OnAttack:Connect(function(entity, event)\n  print(\"hit\", entity.Name)\n  -- E.CancelEvent(event) stops the hit\nend)\n\nE.OnBreak:Connect(function(block, event)\n  print(\"breaking\", block)\nend)\n",
            null),
        new Template("Library module", "For require(\"name\") in other scripts",
            "-- %s: use it with  local M = require(\"%s\")\nlocal M = {}\n\nfunction M.hello(name)\n  print(\"Hello, \" .. tostring(name))\nend\n\nreturn M\n",
            null));
    static final int LIBRARY = TEMPLATES.size() - 1;

    private static final String[] LANG_LABEL = {"Lua", "Python", "Blocks"};
    private static final String[] LANG_EXT = {".lua", ".py", ".blocks.lua"};
    private static final String[] LANG_ADDON = {null, "pycode", "scratchcode"};

    final Kind kind;
    private final String startFolder;   // the folder chosen when the dialog opened ("" = scripts)
    private final String renaming;      // RENAME: the entry's path
    String folder;
    int lang;
    int template = 1;
    private boolean templatePicked;

    // text field
    String text;
    private int cursor, anchor;
    private long blinkFrom = System.currentTimeMillis();

    // layout of the last frame (for clicks)
    private int x0, y0, w, h;
    private final List<int[]> langBoxes = new ArrayList<>(), folderBoxes = new ArrayList<>(), templateRows = new ArrayList<>();
    private final List<String> folderChoices = new ArrayList<>();
    private int okX, okY, cancelX, fieldX, fieldY, fieldW;
    static final int BTN_W = 56;

    FileDialog(Kind kind, String folder, String renaming) {
        this.kind = kind;
        this.startFolder = folder;
        this.folder = folder;
        this.renaming = renaming;
        if (kind == Kind.RENAME) {
            String name = renaming.substring(renaming.lastIndexOf('/') + 1);
            text = name;
            // select the name without its extension, like a file manager does
            String lower = name.toLowerCase(Locale.ROOT);
            int dot = lower.endsWith(".blocks.lua") ? name.length() - 11 : name.lastIndexOf('.');
            anchor = 0;
            cursor = dot > 0 ? dot : name.length();
        } else {
            text = kind == Kind.NEW_FILE ? "new_script" : "new_folder";
            anchor = 0;
            cursor = text.length();
        }
        if ("libraries".equals(folder) && kind == Kind.NEW_FILE) template = LIBRARY;
        folderChoices.add("");
        if (!folder.isEmpty() && !ScriptManager.isSystemFolder(folder)) folderChoices.add(folder);
        folderChoices.addAll(List.of("autorun", "libraries"));
    }

    /** Python has the first three templates; Lua has them all. */
    private int templateCount() { return lang == 1 ? 3 : TEMPLATES.size(); }

    /** The template in use: a Lua-only pick falls back to "Toggle on a key" in Python, and comes back in Lua. */
    private int pick() { return template < templateCount() ? template : 1; }

    /** The theme colour, dark: the background of what is picked. */
    private static int tint() {
        int c = Ui.ACCENT;
        return 0xFF000000 | ((((c >> 16) & 255) / 4 + 14) << 16) | ((((c >> 8) & 255) / 4 + 16) << 8) | ((c & 255) / 4 + 22);
    }

    static boolean langAvailable(int i) { return LANG_ADDON[i] == null || Addons.enabled(LANG_ADDON[i]); }

    String extension() { return LANG_EXT[lang]; }

    /** The template text for a file, or null when the language has none (blocks start empty). */
    String content(String fileName) {
        if (lang == 2) return null;
        Template t = TEMPLATES.get(pick());
        String base = fileName.replaceAll("\\.(blocks\\.lua|lua|py)$", "");
        if (pick() == 1) return CodeEditor.template(fileName);
        String body = lang == 1 ? t.python() : t.lua();
        if (body == null) body = lang == 1 ? TEMPLATES.get(0).python() : TEMPLATES.get(0).lua();
        int i = body.indexOf("%s");
        if (i >= 0) body = body.substring(0, i) + fileName + body.substring(i + 2);
        return body.replace("%s", base);   // the library template names its module without the extension
    }

    /** The typed name with the extension of the chosen language (a typed .lua / .py wins). */
    private String withExt(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        if (l.endsWith(".lua") || l.endsWith(".py")) return name;
        return name + extension();
    }

    /** The path that Create makes, or throws with the reason it cannot. */
    String target() {
        String name = ScriptManager.cleanPath(text);
        return switch (kind) {
            case NEW_FILE -> ScriptManager.uniqueName(join(folder, withExt(name)));
            case NEW_FOLDER -> ScriptManager.uniqueName(join(folder, name));
            case RENAME -> {
                boolean file = !java.nio.file.Files.isDirectory(ScriptManager.resolveSafe(renaming));
                String parent = renaming.lastIndexOf('/') < 0 ? "" : renaming.substring(0, renaming.lastIndexOf('/'));
                String to = join(parent, file ? withRenameExt(name) : name);
                yield to.equals(renaming) ? to : ScriptManager.uniqueName(to);
            }
        };
    }

    private static String withRenameExt(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        return l.endsWith(".lua") || (l.endsWith(".py") && Addons.enabled("pycode")) ? name : name + ".lua";
    }

    String typedName() { try { return ScriptManager.cleanPath(text); } catch (IllegalArgumentException e) { return text; } }

    private static String join(String folder, String name) { return folder.isEmpty() ? name : folder + "/" + name; }

    // ------------------------------------------------------------------ drawing

    void render(GuiGraphicsExtractor g, Font font, int sw, int sh, int mx, int my) {
        boolean file = kind == Kind.NEW_FILE;
        w = Math.min(300, sw - 20);
        int templates = file && lang != 2 ? templateCount() : 0;
        h = 44 + (file ? 36 + (lang == 2 ? 14 : 13 + templates * 12) + 4 : 0) + 34;
        x0 = (sw - w) / 2;
        y0 = Math.max(4, (sh - h) / 2);
        g.fill(0, 0, sw, sh, 0x99000000);
        Ui.panel(g, x0, y0, w, h, 0xF4161A24);
        g.fill(x0, y0, x0 + w, y0 + 2, Ui.ACCENT);
        String title = switch (kind) {
            case NEW_FILE -> "New script";
            case NEW_FOLDER -> "New folder";
            case RENAME -> "Rename " + renaming.substring(renaming.lastIndexOf('/') + 1);
        };
        String keys = file ? "Up/Down: template   Tab: language" : "Enter: OK   Esc: cancel";
        int kw = Ui.width(font, keys);
        Ui.text(g, font, Ui.fit(font, title, w - 30 - kw), x0 + 10, y0 + 8, Ui.TEXT);
        Ui.text(g, font, keys, x0 + w - 10 - kw, y0 + 8, 0xFF5C6880);
        int y = y0 + 22;

        // name field: the selection, the cursor and (for a new script) the extension in grey after the text
        fieldX = x0 + 10; fieldY = y; fieldW = w - 20;
        g.fill(fieldX, y, fieldX + fieldW, y + 16, 0xFF10131A);
        g.outline(fieldX, y, fieldW, 16, Ui.ACCENT);
        int tx = fieldX + 4, ty = y + 4;
        int a = Math.min(anchor, cursor), b = Math.max(anchor, cursor);
        if (a != b) g.fill(tx + Ui.width(font, text.substring(0, a)), y + 3, tx + Ui.width(font, text.substring(0, b)), y + 13, 0x995B8CFF);
        Ui.text(g, font, text, tx, ty, Ui.TEXT);
        if (file && !text.toLowerCase(Locale.ROOT).matches(".*\\.(lua|py)$")) Ui.text(g, font, extension(), tx + Ui.width(font, text), ty, Ui.MUTED);
        if ((System.currentTimeMillis() - blinkFrom) % 1000 < 550) {
            int cx = tx + Ui.width(font, text.substring(0, cursor));
            g.fill(cx, y + 3, cx + 1, y + 13, Ui.TEXT);
        }
        y += 22;

        if (file) {
            // language
            Ui.text(g, font, "Language", x0 + 10, y + 3, Ui.MUTED);
            langBoxes.clear();
            int cx = x0 + 70;
            for (int i = 0; i < LANG_LABEL.length; i++) {
                int bw = Ui.width(font, LANG_LABEL[i]) + 14;
                boolean on = i == lang, ok = langAvailable(i);
                chip(g, font, cx, y, bw, LANG_LABEL[i], on, ok, Ui.inside(mx, my, cx, y, bw, 13));
                langBoxes.add(new int[]{cx, y, bw});
                cx += bw + 4;
            }
            y += 18;
            // folder
            Ui.text(g, font, "Folder", x0 + 10, y + 3, Ui.MUTED);
            folderBoxes.clear();
            cx = x0 + 70;
            for (String f : folderChoices) {
                String label = f.isEmpty() ? "scripts" : f;
                int bw = Math.min(90, Ui.width(font, label) + 14);
                if (cx + bw > x0 + w - 8) break;
                chip(g, font, cx, y, bw, label, f.equals(folder), true, Ui.inside(mx, my, cx, y, bw, 13));
                folderBoxes.add(new int[]{cx, y, bw});
                cx += bw + 4;
            }
            y += 18;
            // template
            templateRows.clear();
            if (lang == 2) {
                Ui.text(g, font, "Blocks start empty: drag them in from the left.", x0 + 10, y + 2, Ui.MUTED);
                y += 14;
            } else {
                Ui.text(g, font, "Start with", x0 + 10, y + 2, Ui.MUTED);
                y += 13;
                for (int i = 0; i < templateCount(); i++) {
                    Template t = TEMPLATES.get(i);
                    boolean on = i == pick(), hover = Ui.inside(mx, my, x0 + 8, y, w - 16, 12);
                    if (on) g.fill(x0 + 8, y, x0 + w - 8, y + 12, tint());
                    else if (hover) g.fill(x0 + 8, y, x0 + w - 8, y + 12, Ui.HOVER);
                    if (on) g.fill(x0 + 8, y, x0 + 10, y + 12, Ui.ACCENT);
                    Ui.text(g, font, t.name(), x0 + 14, y + 2, on ? Ui.ACCENT : Ui.TEXT);
                    Ui.text(g, font, Ui.fit(font, t.about(), w - 120), x0 + 112, y + 2, Ui.MUTED);
                    templateRows.add(new int[]{x0 + 8, y, w - 16});
                    y += 12;
                }
            }
            y += 4;
        }

        // what Create makes
        String preview;
        int color = Ui.MUTED;
        try {
            String to = target();
            String typed = kind == Kind.NEW_FILE ? join(folder, withExt(typedName())) : null;
            preview = (kind == Kind.RENAME ? "Becomes scripts/" : "Creates scripts/") + to;
            if (typed != null && !typed.equals(to)) { preview = "Name taken, creates scripts/" + to; color = Ui.WARN; }
            if (kind == Kind.NEW_FILE && "autorun".equals(folder)) preview += "  (runs when the game starts)";
        } catch (IllegalArgumentException e) {
            preview = e.getMessage();
            color = Ui.DANGER;
        }
        Ui.text(g, font, Ui.fit(font, preview, w - 20), x0 + 10, y, color);
        y += 14;
        okX = x0 + w - 10 - BTN_W; okY = y; cancelX = okX - 4 - BTN_W;
        Ui.button(g, font, cancelX, y, BTN_W, 14, "Cancel", Ui.inside(mx, my, cancelX, y, BTN_W, 14), 0);
        Ui.button(g, font, okX, y, BTN_W, 14, kind == Kind.RENAME ? "Rename" : "Create", Ui.inside(mx, my, okX, y, BTN_W, 14), color == Ui.DANGER ? 0 : Ui.ACCENT);
    }

    private static void chip(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, boolean on, boolean ok, boolean hover) {
        g.fill(x, y, x + w, y + 13, on ? tint() : hover && ok ? Ui.HOVER : 0xFF1C2230);
        g.outline(x, y, w, 13, on ? Ui.ACCENT : Ui.BORDER);
        String s = Ui.fit(font, label, w - 6);
        Ui.text(g, font, s, x + (w - Ui.width(font, s)) / 2, y + 3, on ? Ui.ACCENT : ok ? Ui.TEXT : 0xFF5C6880);
    }

    /** The tooltip under the mouse, or null. */
    String tooltip(int mx, int my) {
        for (int i = 0; i < langBoxes.size(); i++) {
            int[] r = langBoxes.get(i);
            if (Ui.inside(mx, my, r[0], r[1], r[2], 13) && !langAvailable(i)) return "Turn on " + (i == 1 ? "PyCode" : "ScratchCode") + " in the launcher's Addons tab";
        }
        for (int i = 0; i < folderBoxes.size(); i++) {
            int[] r = folderBoxes.get(i);
            if (!Ui.inside(mx, my, r[0], r[1], r[2], 13)) continue;
            String f = folderChoices.get(i);
            return switch (f) {
                case "" -> "The scripts folder itself";
                case "autorun" -> "Scripts here run by themselves when the game starts";
                case "libraries" -> "Modules for require(\"name\")";
                default -> "The folder you selected";
            };
        }
        return null;
    }

    // ------------------------------------------------------------------ input

    enum Result { NONE, OK, CANCEL }

    Result mouseClicked(double mx, double my) {
        if (!Ui.inside(mx, my, x0, y0, w, h)) return Result.CANCEL;
        if (Ui.inside(mx, my, okX, okY, BTN_W, 14)) return Result.OK;
        if (Ui.inside(mx, my, cancelX, okY, BTN_W, 14)) return Result.CANCEL;
        if (Ui.inside(mx, my, fieldX, fieldY, fieldW, 16)) {
            Font font = Minecraft.getInstance().font;
            int px = (int) mx - fieldX - 4, best = 0;
            for (int i = 0; i <= text.length(); i++) if (Ui.width(font, text.substring(0, i)) <= px + 2) best = i;
            cursor = anchor = best;
            blinkFrom = System.currentTimeMillis();
            return Result.NONE;
        }
        for (int i = 0; i < langBoxes.size(); i++) {
            int[] r = langBoxes.get(i);
            if (Ui.inside(mx, my, r[0], r[1], r[2], 13) && langAvailable(i)) setLang(i);
        }
        for (int i = 0; i < folderBoxes.size(); i++) {
            int[] r = folderBoxes.get(i);
            if (Ui.inside(mx, my, r[0], r[1], r[2], 13)) setFolder(folderChoices.get(i));
        }
        for (int i = 0; i < templateRows.size(); i++) {
            int[] r = templateRows.get(i);
            if (Ui.inside(mx, my, r[0], r[1], r[2], 12)) { template = i; templatePicked = true; }
        }
        return Result.NONE;
    }

    private void setLang(int i) {
        lang = i;
        // a typed extension follows the language
        String l = text.toLowerCase(Locale.ROOT);
        for (String ext : new String[]{".blocks.lua", ".lua", ".py"}) {
            if (l.endsWith(ext)) { text = text.substring(0, text.length() - ext.length()); cursor = anchor = text.length(); break; }
        }
    }

    private void setFolder(String f) {
        folder = f;
        if (!templatePicked) template = "libraries".equals(f) && lang != 1 ? LIBRARY : 1;
    }

    Result keyPressed(KeyEvent e) {
        int key = e.key();
        boolean ctrl = e.hasControlDown(), shift = e.hasShiftDown();
        Minecraft mc = Minecraft.getInstance();
        blinkFrom = System.currentTimeMillis();
        switch (key) {
            case InputConstants.KEY_ESCAPE -> { return Result.CANCEL; }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { return Result.OK; }
            case InputConstants.KEY_UP -> { if (kind == Kind.NEW_FILE && lang != 2) { template = (pick() + templateCount() - 1) % templateCount(); templatePicked = true; } }
            case InputConstants.KEY_DOWN -> { if (kind == Kind.NEW_FILE && lang != 2) { template = (pick() + 1) % templateCount(); templatePicked = true; } }
            case InputConstants.KEY_TAB -> {
                if (kind == Kind.NEW_FILE) {
                    int n = lang;
                    do n = (n + (shift ? LANG_LABEL.length - 1 : 1)) % LANG_LABEL.length; while (!langAvailable(n));
                    setLang(n);
                }
            }
            case InputConstants.KEY_LEFT -> move(ctrl ? wordLeft() : Math.max(0, cursor - (hasSel() && !shift ? 0 : 1)), shift, -1);
            case InputConstants.KEY_RIGHT -> move(ctrl ? wordRight() : Math.min(text.length(), cursor + (hasSel() && !shift ? 0 : 1)), shift, 1);
            case InputConstants.KEY_HOME -> move(0, shift, 0);
            case InputConstants.KEY_END -> move(text.length(), shift, 0);
            case InputConstants.KEY_BACKSPACE -> {
                if (hasSel()) deleteSel();
                else if (cursor > 0) { int from = ctrl ? wordLeft() : cursor - 1; text = text.substring(0, from) + text.substring(cursor); cursor = anchor = from; }
            }
            case InputConstants.KEY_DELETE -> {
                if (hasSel()) deleteSel();
                else if (cursor < text.length()) { int to = ctrl ? wordRight() : cursor + 1; text = text.substring(0, cursor) + text.substring(to); }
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
        if (text.length() + s.length() > 120) s = s.substring(0, Math.max(0, 120 - text.length()));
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

    /** Moves the cursor; without Shift a selection collapses to its side first. */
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
