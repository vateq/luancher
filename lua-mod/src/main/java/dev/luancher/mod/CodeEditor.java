package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One open file in the Luancher workspace: syntax colors, API suggestions (Tab/Enter), Ctrl+S save,
 * F5 / Ctrl+Enter save and run, undo/redo, selection, comment toggling, auto-indent, and the script's output.
 * Drawn inside the rectangle given by {@link #setBounds}.
 */
final class CodeEditor extends ScriptTab {
    private final Minecraft mc = Minecraft.getInstance();
    private final Font font = mc.font;
    private int x0, y0, width, height;
    private final List<StringBuilder> lines = new ArrayList<>();
    private int cl, cc;           // caret line/column
    private int al = -1, ac = -1; // selection anchor
    private int scrollLine;
    private int scrollX;
    private boolean modified;
    private String status = "";
    private long statusUntil;
    private final ArrayDeque<String[]> undo = new ArrayDeque<>();
    private final ArrayDeque<String[]> redo = new ArrayDeque<>();
    private long lastEditTime;
    private boolean mouseSelecting;
    /** Dragging the scrollbar thumb (1) or the minimap (2). */
    private int scrollDrag;
    private double dragOffset;
    private long lastClick;

    // Suggestions
    private final List<Completion> shown = new ArrayList<>();
    private int selected;
    private int compTop;                      // first suggestion row shown (the list scrolls)
    private int compX, compY, compW, compH;   // where the suggestion box was drawn
    private static final int COMP_ROWS = 10;
    private String completionPrefix = "";

    record Completion(String path, String label, String detail, boolean function) {}

    private static List<Completion> api;

    private static final int TOP = 20, PAD = 4, GUTTER = 30;
    private static final Set<String> KEYWORDS = Set.of("and", "break", "do", "else", "elseif", "end", "false", "for", "function",
        "if", "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while");
    private static final Set<String> PY_KEYWORDS = Set.of("and", "as", "assert", "break", "class", "continue", "def", "del", "elif",
        "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or", "pass",
        "raise", "return", "try", "while", "with", "yield", "True", "False", "None");
    private static final Set<String> PY_BUILTINS = Set.of("Services", "Enum", "game", "wait", "print", "len", "range", "str", "int",
        "float", "bool", "list", "dict", "set", "tuple", "min", "max", "sum", "abs", "round", "sorted", "enumerate", "zip", "any", "all",
        "isinstance", "type", "super", "self", "map", "filter", "reversed", "Color3", "Vector3", "UDim2", "math", "random", "time");
    private static final Set<String> GLOBALS = Set.of("Services", "Enum", "UDim2", "UDim", "Color3", "Vector3", "Vector2",
        "game", "wait", "spawn", "print", "warn", "on", "once", "script", "ticks", "waitTicks", "pcall",
        "tostring", "tonumber", "pairs", "ipairs", "type", "math", "string", "table", "os", "select", "error", "assert", "unpack");

    CodeEditor(String relName) {
        this.fileName = relName;
        reload(relName);
    }

    /** Python file: Python colors, 4-space indents and # comments. */
    private boolean py() { return fileName.toLowerCase(Locale.ROOT).endsWith(".py"); }

    private void reload(String relName) {
        lines.clear();
        String text;
        Path file = ScriptManager.scriptsDir().resolve(relName);
        if (Files.exists(file)) {
            try {
                text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\t", "  ");
                if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
            } catch (Exception e) {
                text = "-- Could not read the file: " + e.getMessage();
            }
        } else {
            text = template(relName);
            modified = true;
        }
        for (String s : text.split("\n", -1)) lines.add(new StringBuilder(s));
        if (lines.isEmpty()) lines.add(new StringBuilder());
    }

    @Override
    String code() { return text(); }

    static String template(String name) {
        if (name.toLowerCase(Locale.ROOT).endsWith(".py")) {
            return "# " + name + "\n"
                + "ps = Services.PlayerService\n\n"
                + "def fast():\n"
                + "    ps.SetSpeed(2)\n"
                + "    print(\"Fast!\")\n\n"
                + "def normal():\n"
                + "    ps.SetSpeed(1)\n"
                + "    print(\"Normal\")\n\n"
                + "Services.BindService.CreateBind(bind=Enum.KeyCode.G, bindtype=Enum.BindType.Toggle, bindstart=fast, bindend=normal)\n";
        }
        return "-- " + name + "\n"
            + "local ps = Services.PlayerService\n\n"
            + "Services.BindService.CreateBind({\n"
            + "  bind = Enum.KeyCode.G,\n"
            + "  bindtype = Enum.BindType.Toggle,\n"
            + "  bindstart = function() ps.SetSpeed(2) print(\"Fast!\") end,\n"
            + "  bindend = function() ps.SetSpeed(1) print(\"Normal\") end,\n"
            + "})\n";
    }

    void setBounds(int x, int y, int w, int h) { x0 = x; y0 = y; width = w; height = h; }

    boolean modified() { return modified; }

    long executions() { return ScriptManager.runningCount(fileName); }

    LuaScript script() { return ScriptManager.last(fileName); }

    // ------------------------------------------------------------------ geometry

    private float es() { return (float) ClientConfig.get().editorScale; }

    private int lineH() { return Math.round(10 * es()); }

    private int areaX() { return x0; }

    private int areaY() { return y0; }

    /** Width of the text area: the editor minus the scrollbar and the minimap on the right. */
    private int areaW() { return width - sideW(); }

    private static final int BAR_W = 6;

    private int mapW() { return width >= 320 ? Math.min(80, width / 8) : 0; }

    private int sideW() { return BAR_W + mapW(); }

    private int maxScroll() { return Math.max(0, lines.size() - visibleLines()); }

    /** Pixels per line in the minimap (smaller for long files, so the whole file fits). */
    private float mapRow() { return Math.max(0.25f, Math.min(2f, (areaH() - 4) / (float) Math.max(1, lines.size()))); }

    private int outputH() { return Math.max(30, Math.min(64, height / 5)); }

    private int areaH() { return height - outputH() - 14; }

    private int visibleLines() { return Math.max(1, areaH() / lineH()); }

    private int textX() { return areaX() + Math.round(GUTTER * es()); }

    private int colX(int line, int col) {
        if (line < 0 || line >= lines.size()) return textX() - scrollX;
        StringBuilder ln = lines.get(line);
        String s = ln.substring(0, Math.max(0, Math.min(col, ln.length())));
        return textX() + Math.round(Ui.codeWidth(font, s) * es()) - scrollX;
    }

    // ------------------------------------------------------------------ drawing

    void render(GuiGraphicsExtractor g, int mx, int my) {
        int ax = areaX(), ay = areaY(), aw = areaW(), ah = areaH();
        Ui.panel(g, ax, ay, aw, ah, 0xFF10131A);
        int lh = lineH();
        float s = es();
        int errLine = errorLine();
        g.enableScissor(ax + 1, ay + 1, ax + aw - 1, ay + ah - 1);
        boolean inBlockComment = blockCommentBefore(scrollLine);
        for (int i = 0; i < visibleLines() + 1 && scrollLine + i < lines.size(); i++) {
            int ln = scrollLine + i;
            int y = ay + 2 + i * lh;
            if (ln == errLine) g.fill(ax + 1, y - 1, ax + aw - 1, y + lh - 1, 0x40FF5D6C);
            if (ln == cl) g.fill(ax + 1, y - 1, ax + aw - 1, y + lh - 1, 0x18FFFFFF);
            drawSelection(g, ln, y, lh);
            String num = String.valueOf(ln + 1);
            drawScaled(g, num, ax + Math.round((GUTTER - 4) * s) - Math.round(Ui.codeWidth(font, num) * s), y, ln == cl ? Ui.TEXT : 0xFF555D70, s);
            inBlockComment = drawLine(g, lines.get(ln).toString(), textX() - scrollX, y, s, inBlockComment);
        }
        // caret
        if (cl >= scrollLine && cl < scrollLine + visibleLines() + 1 && (System.currentTimeMillis() / 530) % 2 == 0) {
            int cx = colX(cl, cc);
            int cy = ay + 2 + (cl - scrollLine) * lh;
            g.fill(cx, cy - 1, cx + 1, cy + lh - 2, 0xFFFFFFFF);
        }
        g.disableScissor();
        g.fill(ax + Math.round(GUTTER * s) - 3, ay + 1, ax + Math.round(GUTTER * s) - 2, ay + ah - 1, Ui.BORDER);

        drawScrollbar(g, mx, my);
        drawMinimap(g, mx, my);

        drawCompletions(g, mx, my);
        drawOutput(g);
        drawStatus(g);
    }

    private int[] thumb() {
        int ah = areaH(), total = Math.max(lines.size(), 1), vis = visibleLines();
        int h = Math.max(16, Math.min(ah - 2, (int) ((long) (ah - 2) * vis / Math.max(vis, total))));
        int max = maxScroll();
        int y = areaY() + 1 + (max == 0 ? 0 : (int) ((long) (ah - 2 - h) * scrollLine / max));
        return new int[]{y, h};
    }

    private void drawScrollbar(GuiGraphicsExtractor g, int mx, int my) {
        int x = areaX() + areaW(), ay = areaY(), ah = areaH();
        g.fill(x, ay, x + BAR_W, ay + ah, 0xFF0C0F15);
        if (maxScroll() == 0) return;
        int[] t = thumb();
        boolean hover = scrollDrag == 1 || Ui.inside(mx, my, x, ay, BAR_W, ah);
        g.fill(x + 1, t[0], x + BAR_W - 1, t[0] + t[1], hover ? 0xFF6B7591 : 0xFF3A4152);
        // error and caret marks on the scrollbar
        int err = errorLine();
        if (err >= 0) { int ey = ay + 1 + (int) ((long) (ah - 3) * err / Math.max(1, lines.size())); g.fill(x, ey, x + BAR_W, ey + 2, Ui.DANGER); }
        int cy = ay + 1 + (int) ((long) (ah - 3) * cl / Math.max(1, lines.size()));
        g.fill(x, cy, x + BAR_W, cy + 1, 0xFFE6E6E6);
    }

    private int mapTop() {
        // When the whole file does not fit, the minimap scrolls with the editor.
        float row = mapRow();
        float total = lines.size() * row, room = areaH() - 4;
        if (total <= room) return 0;
        int max = maxScroll();
        return max == 0 ? 0 : Math.round((total - room) * scrollLine / max);
    }

    private void drawMinimap(GuiGraphicsExtractor g, int mx, int my) {
        int w = mapW();
        if (w == 0) return;
        int x = areaX() + areaW() + BAR_W, ay = areaY(), ah = areaH();
        g.fill(x, ay, x + w, ay + ah, 0xFF0E1117);
        g.fill(x, ay, x + 1, ay + ah, Ui.BORDER);
        float row = mapRow();
        int top = mapTop();
        g.enableScissor(x + 1, ay + 1, x + w - 1, ay + ah - 1);
        float scale = (w - 6) / 120f; // 120 columns fill the map
        int err = errorLine();
        int first = Math.max(0, (int) (top / row));
        boolean inBlock = blockCommentBefore(first);
        for (int ln = first; ln < lines.size(); ln++) {
            float fy = ay + 2 + ln * row - top;
            if (fy > ay + ah) break;
            String t = lines.get(ln).toString();
            int y = (int) fy, h = Math.max(1, Math.round(row) - (row >= 2 ? 1 : 0));
            if (ln == err) g.fill(x + 1, y, x + w - 1, y + Math.max(1, Math.round(row)), 0x90FF5D6C);
            int indent = 0;
            while (indent < t.length() && (t.charAt(indent) == ' ' || t.charAt(indent) == '\t')) indent++;
            String body = t.substring(indent).stripTrailing();
            if (body.isEmpty()) continue;
            int color;
            if (inBlock || body.startsWith("--")) color = 0xB05C6370;
            else if (FN.matcher(body).find()) color = 0xD0C678DD;
            else if (KW.matcher(body).find()) color = 0xC0E5C07B;
            else if (body.indexOf('"') >= 0) color = 0xB098C379;
            else color = 0xA0ABB2BF;
            if (body.startsWith("--[[")) inBlock = !body.contains("]]");
            else if (inBlock && body.contains("]]")) inBlock = false;
            int bx = x + 3 + Math.round(indent * scale);
            int bw = Math.max(1, Math.round(Math.min(body.length(), 120 - Math.min(indent, 119)) * scale));
            g.fill(bx, y, Math.min(x + w - 2, bx + bw), y + h, color);
        }
        // the visible part of the file
        int vy = (int) (ay + 2 + scrollLine * row - top);
        int vh = Math.max(4, Math.round(visibleLines() * row));
        boolean hover = scrollDrag == 2 || Ui.inside(mx, my, x, ay, w, ah);
        g.fill(x + 1, vy, x + w - 1, vy + vh, hover ? 0x30FFFFFF : 0x1CFFFFFF);
        g.outline(x + 1, vy, w - 2, vh, 0x40FFFFFF);
        g.disableScissor();
    }

    private static final Pattern FN = Pattern.compile("^(local\\s+)?function\\b");
    private static final Pattern KW = Pattern.compile("^(if|for|while|repeat|return|end|else|elseif|until|do)\\b");

    /** Scrolls so that the scrollbar thumb / minimap viewport is at the mouse. */
    private void dragScroll(double my) {
        int max = maxScroll();
        if (max == 0) return;
        if (scrollDrag == 1) {
            int[] t = thumb();
            double room = areaH() - 2 - t[1];
            double frac = room <= 0 ? 0 : (my - dragOffset - areaY() - 1) / room;
            scrollLine = (int) Math.round(Math.max(0, Math.min(1, frac)) * max);
        } else {
            float row = mapRow();
            double line = (my - areaY() - 2 + mapTop()) / row - visibleLines() / 2.0;
            scrollLine = (int) Math.max(0, Math.min(max, Math.round(line)));
        }
    }

    private void drawScaled(GuiGraphicsExtractor g, String text, float x, int y, int color, float s) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(s, s);
        Ui.code(g, font, text, 0, 0, color);
        g.pose().popMatrix();
    }

    private void drawSelection(GuiGraphicsExtractor g, int ln, int y, int lh) {
        int[] sel = selection();
        if (sel == null || ln < sel[0] || ln > sel[2]) return;
        int from = ln == sel[0] ? sel[1] : 0;
        int to = ln == sel[2] ? sel[3] : lines.get(ln).length();
        int x1 = colX(ln, from), x2 = colX(ln, to) + (ln != sel[2] ? 4 : 0);
        g.fill(x1, y - 1, x2, y + lh - 1, 0x803D6BDC);
    }

    /** Draws one line with Lua syntax colors. Returns whether a --[[ block comment continues to the next line. */
    private boolean drawLine(GuiGraphicsExtractor g, String line, int x, int y, float s, boolean inBlock) {
        if (py()) { drawLinePy(g, line, x, y, s); return false; }
        int i = 0, n = line.length();
        float px = x;
        while (i < n) {
            int start = i;
            int color;
            if (inBlock) {
                int end = line.indexOf("]]", i);
                i = end < 0 ? n : end + 2;
                if (end >= 0) inBlock = false;
                color = 0xFF6A7387;
            } else {
                char c = line.charAt(i);
                if (c == '-' && i + 1 < n && line.charAt(i + 1) == '-') {
                    if (line.startsWith("--[[", i)) {
                        int end = line.indexOf("]]", i + 4);
                        i = end < 0 ? n : end + 2;
                        if (end < 0) inBlock = true;
                    } else i = n;
                    color = 0xFF6A7387;
                } else if (c == '"' || c == '\'') {
                    i++;
                    while (i < n && line.charAt(i) != c) { if (line.charAt(i) == '\\') i++; i++; }
                    i = Math.min(n, i + 1);
                    color = 0xFFE6C07B;
                } else if (Character.isDigit(c)) {
                    while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '.')) i++;
                    color = 0xFFD19A66;
                } else if (Character.isLetter(c) || c == '_') {
                    while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) i++;
                    String w = line.substring(start, i);
                    boolean afterDot = start > 0 && (line.charAt(start - 1) == '.' || line.charAt(start - 1) == ':');
                    boolean call = i < n && line.charAt(i) == '(';
                    if (KEYWORDS.contains(w)) color = 0xFFC678DD;
                    else if (!afterDot && GLOBALS.contains(w)) color = 0xFF56B6C2;
                    else if (call) color = 0xFF61AFEF;
                    else if (afterDot && Character.isUpperCase(w.charAt(0))) color = 0xFF98C379;
                    else color = 0xFFE8EBF2;
                } else {
                    i++;
                    color = 0xFFB0B7C6;
                }
            }
            String part = line.substring(start, i);
            drawScaled(g, part, px, y, color, s);
            px += Ui.codeWidth(font, part) * s;
        }
        return inBlock;
    }

    private void drawLinePy(GuiGraphicsExtractor g, String line, int x, int y, float s) {
        int i = 0, n = line.length();
        float px = x;
        while (i < n) {
            int start = i;
            int color;
            char c = line.charAt(i);
            boolean prefixed = (c == 'f' || c == 'r' || c == 'b' || c == 'F' || c == 'R') && i + 1 < n && (line.charAt(i + 1) == '"' || line.charAt(i + 1) == '\'');
            if (c == '#') {
                i = n;
                color = 0xFF6A7387;
            } else if (c == '"' || c == '\'' || prefixed) {
                if (prefixed) i++;
                char q = line.charAt(i);
                boolean triple = line.startsWith(String.valueOf(q).repeat(3), i);
                i += triple ? 3 : 1;
                while (i < n) {
                    if (line.charAt(i) == '\\') { i += 2; continue; }
                    if (triple ? line.startsWith(String.valueOf(q).repeat(3), i) : line.charAt(i) == q) { i += triple ? 3 : 1; break; }
                    i++;
                }
                i = Math.min(n, i);
                color = 0xFFE6C07B;
            } else if (Character.isDigit(c)) {
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '.')) i++;
                color = 0xFFD19A66;
            } else if (c == '@') {
                i++;
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_' || line.charAt(i) == '.')) i++;
                color = 0xFF56B6C2;
            } else if (Character.isLetter(c) || c == '_') {
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) i++;
                String w = line.substring(start, i);
                boolean afterDot = start > 0 && line.charAt(start - 1) == '.';
                boolean call = i < n && line.charAt(i) == '(';
                if (PY_KEYWORDS.contains(w)) color = 0xFFC678DD;
                else if (!afterDot && PY_BUILTINS.contains(w)) color = 0xFF56B6C2;
                else if (call) color = 0xFF61AFEF;
                else if (afterDot && Character.isUpperCase(w.charAt(0))) color = 0xFF98C379;
                else color = 0xFFE8EBF2;
            } else {
                i++;
                color = 0xFFB0B7C6;
            }
            String part = line.substring(start, i);
            drawScaled(g, part, px, y, color, s);
            px += Ui.codeWidth(font, part) * s;
        }
    }

    private boolean blockCommentBefore(int line) {
        if (py()) return false;
        boolean in = false;
        for (int i = 0; i < line && i < lines.size(); i++) {
            String s = lines.get(i).toString();
            int idx = 0;
            while (true) {
                if (in) {
                    int e = s.indexOf("]]", idx);
                    if (e < 0) break;
                    in = false;
                    idx = e + 2;
                } else {
                    int c = s.indexOf("--", idx);
                    if (c < 0) break;
                    if (s.startsWith("--[[", c)) { in = true; idx = c + 4; } else break;
                }
            }
        }
        return in;
    }

    private void drawCompletions(GuiGraphicsExtractor g, int mx, int my) {
        if (shown.isEmpty()) { compW = 0; return; }
        int rows = Math.min(COMP_ROWS, shown.size());
        // Keep the selected row in view.
        if (selected < compTop) compTop = selected;
        if (selected >= compTop + rows) compTop = selected - rows + 1;
        compTop = Math.max(0, Math.min(compTop, shown.size() - rows));
        boolean bar = shown.size() > rows;
        int x = colX(cl, cc - lastSegment(completionPrefix).length());
        int y = areaY() + 2 + (cl - scrollLine + 1) * lineH();
        int w = 0;
        for (int i = compTop; i < compTop + rows; i++) {
            Completion c = shown.get(i);
            w = Math.max(w, Ui.width(font, c.label) + Ui.width(font, c.detail) + 24);
        }
        w = Math.min(Math.max(w, 160), width - 10) + (bar ? 6 : 0);
        if (x + w > x0 + width - 4) x = x0 + width - 4 - w;
        int h = rows * 11 + 4;
        if (y + h > y0 + height - 4) y = areaY() + 2 + (cl - scrollLine) * lineH() - h;
        compX = x; compY = y; compW = w; compH = h;
        g.fill(x, y, x + w, y + h, 0xF8141821);
        g.outline(x, y, w, h, Ui.BLUE);
        int textW = w - (bar ? 6 : 0);
        for (int r = 0; r < rows; r++) {
            int i = compTop + r;
            Completion c = shown.get(i);
            int ry = y + 2 + r * 11;
            if (i == selected) g.fill(x + 1, ry - 1, x + textW - 1, ry + 10, 0xFF2B3D66);
            Ui.text(g, font, c.label, x + 4, ry, c.function ? 0xFF61AFEF : 0xFF98C379);
            String d = Ui.fit(font, c.detail, textW - Ui.width(font, c.label) - 16);
            Ui.text(g, font, d, x + textW - 4 - Ui.width(font, d), ry, Ui.MUTED);
        }
        if (bar) {
            // Scrollbar: track and thumb on the right edge.
            int tx = x + w - 5, ty = y + 2, th = h - 4;
            g.fill(tx, ty, tx + 3, ty + th, 0xFF1E2430);
            int thumbH = Math.max(8, th * rows / shown.size());
            int thumbY = ty + (int) ((long) (th - thumbH) * compTop / Math.max(1, shown.size() - rows));
            g.fill(tx, thumbY, tx + 3, thumbY + thumbH, 0xFF5A6A8C);
        }
        if (shown.size() > 1) {
            String n = (selected + 1) + "/" + shown.size();
            Ui.text(g, font, n, x + w - Ui.width(font, n) - 2, y + h + 1, Ui.MUTED);
        }
    }

    private void drawOutput(GuiGraphicsExtractor g) {
        int y = areaY() + areaH() + 2;
        int h = outputH();
        Ui.panel(g, x0, y, width, h, 0xFF0B0E13);
        List<LuaLog.Entry> all = LuaLog.snapshot();
        List<LuaLog.Entry> mine = new ArrayList<>();
        for (LuaLog.Entry e : all) if (e.source().equals(fileName)) mine.add(e);
        int rows = (h - 4) / 10;
        int from = Math.max(0, mine.size() - rows);
        for (int i = from; i < mine.size(); i++) {
            LuaLog.Entry e = mine.get(i);
            int color = switch (e.level()) { case ERROR -> Ui.DANGER; case WARN -> Ui.WARN; default -> 0xFFB8BFCC; };
            Ui.text(g, font, Ui.fit(font, e.time() + "  " + e.text().replace('\n', ' '), width - 8), x0 + 4, y + 3 + (i - from) * 10, color);
        }
        if (mine.isEmpty()) Ui.text(g, font, "print() output and errors of this script appear here", x0 + 4, y + 4, 0xFF555D70);
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        int y = y0 + height - 11;
        LuaScript s = script();
        String state = s == null ? "not run" : switch (s.status()) {
            case RUNNING -> "● running" + (executions() > 1 ? " ×" + executions() : "");
            case ERROR -> "● error";
            case CLEARED -> "○ reset";
            default -> "○ finished";
        };
        int color = s == null ? Ui.MUTED : switch (s.status()) { case RUNNING -> Ui.ACCENT; case ERROR -> Ui.DANGER; default -> Ui.MUTED; };
        Ui.text(g, font, state, x0 + 2, y, color);
        String pos = "Line " + (cl + 1) + ", col " + (cc + 1) + " · " + lines.size() + " lines";
        Ui.text(g, font, pos, x0 + width - Ui.width(font, pos) - 2, y, Ui.MUTED);
        String msg = System.currentTimeMillis() < statusUntil ? status : "";
        if (!msg.isEmpty()) Ui.text(g, font, Ui.fit(font, msg, width - 190), x0 + 70, y, Ui.ACCENT);
    }

    private int errorLine() {
        LuaScript s = script();
        if (s == null || s.lastError() == null) return -1;
        Matcher m = Pattern.compile(Pattern.quote(fileName) + ":(\\d+):").matcher(s.lastError());
        return m.find() ? Integer.parseInt(m.group(1)) - 1 : -1;
    }

    // ------------------------------------------------------------------ editing primitives

    private String text() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) { if (i > 0) b.append('\n'); b.append(lines.get(i)); }
        return b.toString();
    }

    private void setText(String t) {
        lines.clear();
        for (String s : t.split("\n", -1)) lines.add(new StringBuilder(s));
    }

    private void snapshot(boolean typing) {
        long now = System.currentTimeMillis();
        if (typing && now - lastEditTime < 800 && !undo.isEmpty()) { lastEditTime = now; return; }
        lastEditTime = typing ? now : 0;
        undo.push(new String[]{text(), cl + ":" + cc});
        if (undo.size() > 200) undo.removeLast();
        redo.clear();
    }

    private void restore(String[] st) {
        setText(st[0]);
        String[] p = st[1].split(":");
        cl = Math.min(Integer.parseInt(p[0]), lines.size() - 1);
        cc = Math.min(Integer.parseInt(p[1]), lines.get(cl).length());
        al = -1;
        modified = true;
    }

    /** {startLine, startCol, endLine, endCol} or null. */
    private int[] selection() {
        if (al < 0 || (al == cl && ac == cc)) return null;
        if (al < cl || (al == cl && ac < cc)) return new int[]{al, ac, cl, cc};
        return new int[]{cl, cc, al, ac};
    }

    private String selectedText() {
        int[] s = selection();
        if (s == null) return "";
        if (s[0] == s[2]) return lines.get(s[0]).substring(s[1], s[3]);
        StringBuilder b = new StringBuilder(lines.get(s[0]).substring(s[1]));
        for (int i = s[0] + 1; i < s[2]; i++) b.append('\n').append(lines.get(i));
        b.append('\n').append(lines.get(s[2]), 0, s[3]);
        return b.toString();
    }

    private boolean deleteSelection() {
        int[] s = selection();
        if (s == null) { al = -1; return false; }
        String tail = lines.get(s[2]).substring(s[3]);
        StringBuilder first = lines.get(s[0]);
        first.setLength(s[1]);
        first.append(tail);
        for (int i = s[2]; i > s[0]; i--) lines.remove(i);
        cl = s[0];
        cc = s[1];
        al = -1;
        modified = true;
        return true;
    }

    private void insert(String t) {
        deleteSelection();
        String[] parts = t.split("\n", -1);
        StringBuilder line = lines.get(cl);
        String tail = line.substring(cc);
        line.setLength(cc);
        line.append(parts[0]);
        int newLine = cl;
        for (int i = 1; i < parts.length; i++) {
            lines.add(++newLine, new StringBuilder(parts[i]));
        }
        cl = newLine;
        cc = lines.get(cl).length();
        lines.get(cl).append(tail);
        modified = true;
    }

    private String indentOf(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return s.substring(0, i);
    }

    private String tab() { return py() ? "    " : " ".repeat(ClientConfig.get().editorTabSize); }

    private void newline() {
        if (py()) {
            String cur = lines.get(cl).toString();
            String before = cur.substring(0, cc);
            String indent = indentOf(cur);
            String t = before.replaceAll("\\s+#.*$", "").trim();
            if (t.endsWith(":")) indent += tab();
            else if (t.matches("^(return|pass|break|continue|raise)\\b.*") && indent.length() >= 4) indent = indent.substring(4);
            insert("\n" + indent);
            return;
        }
        String cur = lines.get(cl).toString();
        String before = cur.substring(0, cc).trim();
        String indent = indentOf(cur);
        boolean opens = before.matches(".*\\b(then|do|else|repeat)$") || before.matches(".*\\bfunction\\b.*\\)$")
            || before.endsWith("{") || before.endsWith("(") || before.matches("^(local\\s+)?function\\b.*");
        String after = cur.substring(cc).trim();
        insert("\n" + indent + (opens ? tab() : ""));
        if (opens && (after.isEmpty() || after.equals("}") || after.equals(")"))) {
            boolean closeBlock = before.matches(".*\\b(then|do|else)$") || before.matches(".*\\bfunction\\b.*\\)$");
            int line = cl, col = cc;
            if (after.isEmpty() && closeBlock && !hasMatchingEnd(line)) {
                insert("\n" + indent + "end");
            } else if (!after.isEmpty()) {
                insert("\n" + indent);
            }
            cl = line;
            cc = col;
        }
    }

    /** Rough check whether the block that was just opened already has an `end` at the same indent below. */
    private boolean hasMatchingEnd(int fromLine) {
        String indent = indentOf(lines.get(fromLine - 1).toString());
        for (int i = fromLine + 1; i < lines.size(); i++) {
            String s = lines.get(i).toString();
            if (s.isBlank()) continue;
            String ind = indentOf(s);
            if (ind.length() < indent.length()) return false;
            if (ind.equals(indent)) return s.trim().startsWith("end") || s.trim().startsWith("else") || s.trim().startsWith("until") || s.trim().startsWith("}");
        }
        return false;
    }

    private void toggleComment() {
        int[] s = selection();
        int from = s == null ? cl : s[0], to = s == null ? cl : s[2];
        String mark = py() ? "#" : "--";
        boolean allCommented = true;
        for (int i = from; i <= to; i++) if (!lines.get(i).toString().trim().startsWith(mark) && !lines.get(i).toString().isBlank()) allCommented = false;
        for (int i = from; i <= to; i++) {
            StringBuilder l = lines.get(i);
            String ind = indentOf(l.toString());
            if (allCommented) {
                int idx = l.indexOf(mark);
                if (idx >= 0) l.delete(idx, idx + mark.length() + (l.length() > idx + mark.length() && l.charAt(idx + mark.length()) == ' ' ? 1 : 0));
            } else if (!l.toString().isBlank()) l.insert(ind.length(), mark + " ");
        }
        cc = Math.min(cc, lines.get(cl).length());
        modified = true;
    }

    private void indentLines(boolean outdent) {
        int[] s = selection();
        int from = s == null ? cl : s[0], to = s == null ? cl : s[2];
        String t = tab();
        for (int i = from; i <= to; i++) {
            StringBuilder l = lines.get(i);
            if (outdent) {
                int n = 0;
                while (n < t.length() && n < l.length() && l.charAt(n) == ' ') n++;
                l.delete(0, n);
                if (i == cl) cc = Math.max(0, cc - n);
                if (i == al) ac = Math.max(0, ac - n);
            } else {
                l.insert(0, t);
                if (i == cl) cc += t.length();
                if (i == al) ac += t.length();
            }
        }
        modified = true;
    }

    // ------------------------------------------------------------------ save / run

    @Override
    boolean save() {
        try {
            Path file = ScriptManager.scriptsDir().resolve(fileName);
            Files.createDirectories(file.getParent());
            Files.writeString(file, text().replace("\n", System.lineSeparator()), StandardCharsets.UTF_8);
            modified = false;
                ScriptManager.refresh();
            flash("Saved " + fileName);
            return true;
        } catch (Exception e) {
            flash("Could not save: " + e.getMessage());
            return false;
        }
    }

    @Override
    void run() {
        if (!save()) return;
        LuaScript s = ScriptManager.execute(fileName);
        flash(s != null ? "Running " + fileName : "Error: see the console");
    }

    private void flash(String msg) {
        status = msg;
        statusUntil = System.currentTimeMillis() + 3000;
    }

    // ------------------------------------------------------------------ suggestions

    private static List<Completion> api() {
        if (api != null) return api;
        api = new ArrayList<>();
        try (InputStream in = CodeEditor.class.getResourceAsStream("/assets/luancher/lua/completions.txt")) {
            if (in != null) {
                for (String row : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    row = row.trim();
                    if (row.isEmpty() || row.startsWith("#")) continue;
                    String[] p = row.split("\\|", 2);
                    String path = p[0].trim();
                    String detail = p.length > 1 ? p[1].trim() : "";
                    boolean fn = detail.startsWith("(");
                    String label = path.substring(Math.max(path.lastIndexOf('.'), path.lastIndexOf(':')) + 1);
                    api.add(new Completion(path, label, detail, fn));
                }
            }
        } catch (Exception ignored) { }
        return api;
    }

    private static String lastSegment(String prefix) {
        int i = Math.max(prefix.lastIndexOf('.'), prefix.lastIndexOf(':'));
        return prefix.substring(i + 1);
    }

    private String prefixAtCaret() {
        String line = lines.get(cl).toString();
        int i = cc;
        while (i > 0) {
            char c = line.charAt(i - 1);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == ':') i--; else break;
        }
        String p = line.substring(i, cc);
        // Inside a string or comment: no suggestions.
        String before = line.substring(0, i);
        if (before.contains("--")) return "";
        long quotes = before.chars().filter(ch -> ch == '"').count();
        if (quotes % 2 == 1) return "";
        return p;
    }

    private Map<String, String> aliases() {
        Map<String, String> m = new HashMap<>();
        Pattern p = Pattern.compile("^\\s*local\\s+([A-Za-z_]\\w*)\\s*=\\s*([A-Za-z_][\\w.]*)\\s*$");
        for (StringBuilder l : lines) {
            Matcher mm = p.matcher(l);
            if (mm.find()) m.put(mm.group(1), mm.group(2));
        }
        return m;
    }

    private void updateCompletions() {
        shown.clear();
        selected = 0;
        if (!ClientConfig.get().editorAutocomplete) return;
        String prefix = prefixAtCaret();
        completionPrefix = prefix;
        if (prefix.isEmpty() || Character.isDigit(prefix.charAt(0))) return;
        String seg = lastSegment(prefix);
        boolean member = prefix.length() > seg.length();
        if (!member && seg.length() < 2) return;
        String head = prefix.substring(0, prefix.length() - seg.length());
        String norm = head.replace(':', '.');
        Map<String, String> al = aliases();
        int dot = norm.indexOf('.');
        String first = dot < 0 ? norm : norm.substring(0, dot);
        if (al.containsKey(first)) norm = al.get(first) + (dot < 0 ? "" : norm.substring(dot));
        String lowSeg = seg.toLowerCase(Locale.ROOT);
        Set<String> seen = new LinkedHashSet<>();
        List<Completion> starts = new ArrayList<>(), contains = new ArrayList<>();
        for (Completion c : api()) {
            String parent = c.path.substring(0, c.path.length() - c.label.length()).replace(':', '.');
            if (!parent.equals(norm)) continue;
            String low = c.label.toLowerCase(Locale.ROOT);
            if (low.equals(lowSeg) && c.label.equals(seg)) continue;
            if (!seen.add(c.label)) continue;
            if (low.startsWith(lowSeg)) starts.add(c); else if (lowSeg.length() >= 2 && low.contains(lowSeg)) contains.add(c);
        }
        if (!member) {
            // Words already used in this file (locals, functions).
            Pattern w = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{2,}");
            for (StringBuilder l : lines) {
                Matcher m = w.matcher(l);
                while (m.find()) {
                    String word = m.group();
                    if (word.equals(seg) || KEYWORDS.contains(word) || !seen.add(word)) continue;
                    if (word.toLowerCase(Locale.ROOT).startsWith(lowSeg)) starts.add(new Completion(word, word, "in file", false));
                }
            }
        }
        shown.addAll(starts);
        shown.addAll(contains);
        while (shown.size() > 2000) shown.remove(shown.size() - 1);
        compTop = 0;
    }

    private void acceptCompletion() {
        if (shown.isEmpty()) return;
        Completion c = shown.get(selected);
        String seg = lastSegment(completionPrefix);
        StringBuilder line = lines.get(cl);
        line.delete(cc - seg.length(), cc);
        cc -= seg.length();
        String ins = c.label;
        boolean addParen = c.function && (cc + 0 >= line.length() || line.charAt(cc) != '(');
        line.insert(cc, ins + (addParen ? "()" : ""));
        cc += ins.length() + (addParen ? 1 : 0);
        modified = true;
        shown.clear();
    }

    // ------------------------------------------------------------------ input

    private void moveCaret(int line, int col, boolean select) {
        if (select) { if (al < 0) { al = cl; ac = cc; } } else al = -1;
        cl = Math.max(0, Math.min(lines.size() - 1, line));
        cc = Math.max(0, Math.min(lines.get(cl).length(), col));
        ensureVisible();
    }

    private void ensureVisible() {
        if (cl < scrollLine) scrollLine = cl;
        if (cl >= scrollLine + visibleLines()) scrollLine = cl - visibleLines() + 1;
        int cx = colX(cl, cc) + scrollX - textX();
        int viewW = areaW() - Math.round(GUTTER * es()) - 8;
        if (cx - scrollX > viewW) scrollX = cx - viewW;
        if (cx < scrollX) scrollX = Math.max(0, cx - 20);
    }

    private int wordLeft() {
        String l = lines.get(cl).toString();
        int i = cc;
        while (i > 0 && !Character.isLetterOrDigit(l.charAt(i - 1))) i--;
        while (i > 0 && (Character.isLetterOrDigit(l.charAt(i - 1)) || l.charAt(i - 1) == '_')) i--;
        return i;
    }

    private int wordRight() {
        String l = lines.get(cl).toString();
        int i = cc;
        while (i < l.length() && !Character.isLetterOrDigit(l.charAt(i))) i++;
        while (i < l.length() && (Character.isLetterOrDigit(l.charAt(i)) || l.charAt(i) == '_')) i++;
        return i;
    }

    boolean keyPressed(KeyEvent e) {
        int key = e.key();
        boolean ctrl = e.hasControlDown();
        boolean shift = e.hasShiftDown();
        if (!shown.isEmpty()) {
            switch (key) {
                case InputConstants.KEY_DOWN -> { selected = (selected + 1) % shown.size(); return true; }
                case InputConstants.KEY_UP -> { selected = (selected - 1 + shown.size()) % shown.size(); return true; }
                case InputConstants.KEY_PAGEDOWN -> { selected = Math.min(shown.size() - 1, selected + COMP_ROWS); return true; }
                case InputConstants.KEY_PAGEUP -> { selected = Math.max(0, selected - COMP_ROWS); return true; }
                case InputConstants.KEY_TAB, InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    if (!ctrl) { snapshot(false); acceptCompletion(); return true; }
                }
                case InputConstants.KEY_ESCAPE -> { shown.clear(); return true; }
                default -> { }
            }
        }
        if (key == InputConstants.KEY_ESCAPE) return false;
        if (key == InputConstants.KEY_F5 || (ctrl && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER))) { run(); return true; }
        if (ctrl) {
            switch (key) {
                case InputConstants.KEY_S -> { save(); return true; }
                case InputConstants.KEY_A -> { al = 0; ac = 0; cl = lines.size() - 1; cc = lines.get(cl).length(); return true; }
                case InputConstants.KEY_C -> { if (selection() != null) mc.keyboardHandler.setClipboard(selectedText()); return true; }
                case InputConstants.KEY_X -> {
                    if (selection() != null) { snapshot(false); mc.keyboardHandler.setClipboard(selectedText()); deleteSelection(); }
                    else { snapshot(false); mc.keyboardHandler.setClipboard(lines.get(cl) + "\n"); if (lines.size() > 1) lines.remove(cl); else lines.get(0).setLength(0); moveCaret(cl, 0, false); modified = true; }
                    return true;
                }
                case InputConstants.KEY_V -> {
                    snapshot(false);
                    insert(mc.keyboardHandler.getClipboard().replace("\r\n", "\n").replace("\r", "\n").replace("\t", tab()));
                    ensureVisible();
                    return true;
                }
                case InputConstants.KEY_Z -> {
                    if (shift) { if (!redo.isEmpty()) { undo.push(new String[]{text(), cl + ":" + cc}); restore(redo.pop()); } }
                    else if (!undo.isEmpty()) { redo.push(new String[]{text(), cl + ":" + cc}); restore(undo.pop()); }
                    lastEditTime = 0;
                    ensureVisible();
                    return true;
                }
                case InputConstants.KEY_Y -> {
                    if (!redo.isEmpty()) { undo.push(new String[]{text(), cl + ":" + cc}); restore(redo.pop()); }
                    return true;
                }
                case InputConstants.KEY_D -> {
                    snapshot(false);
                    lines.add(cl + 1, new StringBuilder(lines.get(cl)));
                    moveCaret(cl + 1, cc, false);
                    modified = true;
                    return true;
                }
                case InputConstants.KEY_SLASH -> { snapshot(false); toggleComment(); return true; }
                case InputConstants.KEY_SPACE -> { updateCompletionsForced(); return true; }
                case InputConstants.KEY_HOME -> { moveCaret(0, 0, shift); return true; }
                case InputConstants.KEY_END -> { moveCaret(lines.size() - 1, Integer.MAX_VALUE, shift); return true; }
                case InputConstants.KEY_LEFT -> { moveCaret(cl, wordLeft(), shift); return true; }
                case InputConstants.KEY_RIGHT -> { moveCaret(cl, wordRight(), shift); return true; }
                case InputConstants.KEY_BACKSPACE -> {
                    snapshot(false);
                    if (!deleteSelection()) { int w = wordLeft(); lines.get(cl).delete(w, cc); cc = w; modified = true; }
                    updateCompletions();
                    return true;
                }
                default -> { }
            }
        }
        switch (key) {
            case InputConstants.KEY_LEFT -> {
                if (!shift && selection() != null) { int[] s = selection(); moveCaret(s[0], s[1], false); }
                else if (cc > 0) moveCaret(cl, cc - 1, shift); else if (cl > 0) moveCaret(cl - 1, Integer.MAX_VALUE, shift);
                shown.clear();
                return true;
            }
            case InputConstants.KEY_RIGHT -> {
                if (!shift && selection() != null) { int[] s = selection(); moveCaret(s[2], s[3], false); }
                else if (cc < lines.get(cl).length()) moveCaret(cl, cc + 1, shift); else if (cl < lines.size() - 1) moveCaret(cl + 1, 0, shift);
                shown.clear();
                return true;
            }
            case InputConstants.KEY_UP -> { moveCaret(cl - 1, cc, shift); return true; }
            case InputConstants.KEY_DOWN -> { moveCaret(cl + 1, cc, shift); return true; }
            case InputConstants.KEY_PAGEUP -> { moveCaret(cl - visibleLines(), cc, shift); return true; }
            case InputConstants.KEY_PAGEDOWN -> { moveCaret(cl + visibleLines(), cc, shift); return true; }
            case InputConstants.KEY_HOME -> {
                int ind = indentOf(lines.get(cl).toString()).length();
                moveCaret(cl, cc == ind ? 0 : ind, shift);
                return true;
            }
            case InputConstants.KEY_END -> { moveCaret(cl, Integer.MAX_VALUE, shift); return true; }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { snapshot(false); newline(); ensureVisible(); shown.clear(); return true; }
            case InputConstants.KEY_TAB -> {
                snapshot(false);
                if (selection() != null || shift) indentLines(shift);
                else insert(tab().substring(0, tab().length() - (cc % tab().length())));
                return true;
            }
            case InputConstants.KEY_BACKSPACE -> {
                snapshot(true);
                if (!deleteSelection()) {
                    if (cc > 0) {
                        String before = lines.get(cl).substring(0, cc);
                        int n = 1;
                        if (before.isBlank() && before.length() >= tab().length()) n = ((before.length() - 1) % tab().length()) + 1;
                        lines.get(cl).delete(cc - n, cc);
                        cc -= n;
                    } else if (cl > 0) {
                        int len = lines.get(cl - 1).length();
                        lines.get(cl - 1).append(lines.remove(cl));
                        cl--;
                        cc = len;
                    }
                    modified = true;
                }
                updateCompletions();
                ensureVisible();
                return true;
            }
            case InputConstants.KEY_DELETE -> {
                snapshot(true);
                if (!deleteSelection()) {
                    if (cc < lines.get(cl).length()) lines.get(cl).deleteCharAt(cc);
                    else if (cl < lines.size() - 1) lines.get(cl).append(lines.remove(cl + 1));
                    modified = true;
                }
                return true;
            }
            default -> { }
        }
        return false;
    }

    private void updateCompletionsForced() {
        boolean old = ClientConfig.get().editorAutocomplete;
        ClientConfig.get().editorAutocomplete = true;
        updateCompletions();
        ClientConfig.get().editorAutocomplete = old;
    }

    private static final Map<Character, Character> PAIRS = Map.of('(', ')', '[', ']', '{', '}', '"', '"');

    boolean charTyped(CharacterEvent e) {
        if (!e.isAllowedChatCharacter()) return false;
        String s = e.codepointAsString();
        snapshot(true);
        StringBuilder line = lines.get(cl);
        char ch = s.length() == 1 ? s.charAt(0) : 0;
        // Typing a closing character that is already there just steps over it.
        if ((ch == ')' || ch == ']' || ch == '}' || ch == '"') && selection() == null && cc < line.length() && line.charAt(cc) == ch) {
            cc++;
        } else if (PAIRS.containsKey(ch) && selection() == null && (cc >= line.length() || " )]},".indexOf(line.charAt(cc)) >= 0)
            && !(ch == '"' && prefixQuoteOpen(line))) {
            insert(s + PAIRS.get(ch));
            cc--;
        } else {
            insert(s);
        }
        // Dedent `end`, `else`, `elseif`, `until` typed on their own line.
        String t = lines.get(cl).toString().trim();
        if (t.equals("end") || t.equals("else") || t.equals("elseif") || t.equals("until")) {
            String ind = indentOf(lines.get(cl).toString());
            if (cl > 0 && ind.length() >= tab().length() && ind.length() > indentOf(lines.get(cl - 1).toString()).length() - tab().length()
                && indentOf(lines.get(cl - 1).toString()).length() <= ind.length()) {
                lines.get(cl).delete(0, tab().length());
                cc = Math.max(0, cc - tab().length());
            }
        }
        updateCompletions();
        ensureVisible();
        return true;
    }

    private boolean prefixQuoteOpen(StringBuilder line) {
        long q = line.substring(0, cc).chars().filter(c -> c == '"').count();
        return q % 2 == 1;
    }

    private int[] posAt(double mx, double my) {
        int line = scrollLine + (int) ((my - areaY() - 2) / lineH());
        line = Math.max(0, Math.min(lines.size() - 1, line));
        String l = lines.get(line).toString();
        int col = 0;
        float s = es();
        while (col < l.length()) {
            float mid = textX() - scrollX + (Ui.codeWidth(font, l.substring(0, col)) + Ui.codeWidth(font, String.valueOf(l.charAt(col))) / 2f) * s;
            if (mx < mid) break;
            col++;
        }
        return new int[]{line, col};
    }

    boolean mouseClicked(MouseButtonEvent e) {
        double mx = e.x(), my = e.y();
        if (!shown.isEmpty() && compW > 0 && Ui.inside(mx, my, compX, compY, compW, compH)) {
            int r = (int) ((my - compY - 2) / 11);
            int i = compTop + Math.max(0, Math.min(r, Math.min(COMP_ROWS, shown.size()) - 1));
            if (mx >= compX + compW - 7 && shown.size() > COMP_ROWS) {
                // Click on the scrollbar: jump there.
                double f = (my - compY) / (double) compH;
                selected = Math.max(0, Math.min(shown.size() - 1, (int) (f * shown.size())));
                compTop = Math.max(0, Math.min(selected - COMP_ROWS / 2, shown.size() - COMP_ROWS));
                return true;
            }
            selected = i;
            snapshot(false);
            acceptCompletion();
            return true;
        }
        int sx = areaX() + areaW();
        if (Ui.inside(mx, my, sx, areaY(), sideW(), areaH())) {
            shown.clear();
            if (mx < sx + BAR_W) {
                int[] t = thumb();
                scrollDrag = 1;
                if (my >= t[0] && my < t[0] + t[1]) dragOffset = my - t[0];
                else { dragOffset = t[1] / 2.0; dragScroll(my); }
            } else {
                scrollDrag = 2;
                dragScroll(my);
            }
            return true;
        }
        if (Ui.inside(mx, my, areaX(), areaY(), areaW(), areaH())) {
            shown.clear();
                int[] p = posAt(mx, my);
            long now = System.currentTimeMillis();
            boolean shift = e.hasShiftDown();
            moveCaret(p[0], p[1], shift);
            if (now - lastClick < 300 && !shift) {
                int l = wordLeft(), r = wordRight();
                al = cl; ac = l; cc = r;
            }
            lastClick = now;
            mouseSelecting = true;
            if (!shift && al < 0) { al = cl; ac = cc; }
            return true;
        }
        return false;
    }

    boolean mouseDragged(MouseButtonEvent e) {
        if (scrollDrag != 0) { dragScroll(e.y()); return true; }
        if (mouseSelecting) {
            int[] p = posAt(e.x(), e.y());
            cl = p[0];
            cc = p[1];
            ensureVisible();
            return true;
        }
        return false;
    }

    boolean mouseReleased(MouseButtonEvent e) {
        if (scrollDrag != 0) { scrollDrag = 0; return true; }
        boolean was = mouseSelecting;
        mouseSelecting = false;
        if (al == cl && ac == cc) al = -1;
        return was;
    }

    boolean mouseScrolled(double mx, double my, double sy) {
        if (!shown.isEmpty() && compW > 0 && Ui.inside(mx, my, compX, compY, compW, compH)) {
            int rows = Math.min(COMP_ROWS, shown.size());
            compTop = Math.max(0, Math.min(shown.size() - rows, compTop - (int) Math.signum(sy) * 3));
            selected = Math.max(compTop, Math.min(selected, compTop + rows - 1));
            return true;
        }
        scrollLine = Math.max(0, Math.min(maxScroll(), scrollLine - (int) Math.signum(sy) * 3));
        return true;
    }

    void typeForTest(String s) {
        insert(s);
        ensureVisible();
        updateCompletions();
    }
}
