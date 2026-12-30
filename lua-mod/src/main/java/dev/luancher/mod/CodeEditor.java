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
    private String lineEnding = System.lineSeparator();
    private boolean readFailed;
    private String query = "", lastQuery = "", searchResult = "";
    private boolean finding, goToLine, replaceQuery, replacing, editingValue;
    private String needle = "", replacement = "";
    private int searchLine, searchCol;
    private int pendingJump = -1;
    private int followExecution = -1, runLine, runColumn;
    private record Snapshot(String text, int line, int column, Debugger.Points points) {}
    private final ArrayDeque<Snapshot> undo = new ArrayDeque<>();
    private final ArrayDeque<Snapshot> redo = new ArrayDeque<>();
    private Debugger.Points savedPoints, draft;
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
        "game", "wait", "spawn", "print", "warn", "on", "once", "script", "ticks", "waitTicks", "hookfunction", "hookmetamethod", "getnamecallmethod", "pcall",
        "tostring", "tonumber", "pairs", "ipairs", "type", "math", "string", "table", "os", "select", "error", "assert", "unpack");

    CodeEditor(String relName) {
        this.fileName = relName;
        reload(relName);
    }

    /** Python file: Python colors, 4-space indents and # comments. */
    private boolean py() { return ScriptKinds.isPython(fileName); }

    private void reload(String relName) {
        lines.clear();
        String text;
        try {
            text = ScriptManager.disk().readIfPresent(relName);
            if (text == null) {
                text = NameEdit.content(relName);
                modified = true;
            } else {
                lineEnding = text.contains("\r\n") ? "\r\n" : "\n";
                text = text.replace("\r\n", "\n").replace("\t", tab());
                if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
            }
        } catch (Exception e) {
            readFailed = true;
            text = "-- Could not read the file: " + e.getMessage();
        }
        for (String s : text.split("\n", -1)) lines.add(new StringBuilder(s));
        if (lines.isEmpty()) lines.add(new StringBuilder());
    }

    @Override
    String code() { return text(); }

    void setBounds(int x, int y, int w, int h) { x0 = x; y0 = y; width = w; height = h; }

    boolean modified() { return modified; }

    long executions() { return ScriptManager.runningCount(fileName); }

    LuaScript script() { return ScriptManager.last(fileName); }

    // ------------------------------------------------------------------ geometry

    private float es() { return (float) ClientConfig.get().editorScale; }

    private int lineH() { return Math.round(10 * es()); }

    private int areaX() { return x0; }

    private int areaY() { return y0 + (finding ? 18 : 0); }

    /** Width of the text area: the editor minus the scrollbar and the minimap on the right. */
    private int areaW() { return width - sideW(); }

    private static final int BAR_W = 6;

    private int mapW() { return width >= 320 ? Math.min(80, width / 8) : 0; }

    private int sideW() { return BAR_W + mapW(); }

    private int maxScroll() { return Math.max(0, lines.size() - visibleLines()); }

    /** Pixels per line in the minimap (smaller for long files, so the whole file fits). */
    private float mapRow() { return Math.max(0.25f, Math.min(2f, (areaH() - 4) / (float) Math.max(1, lines.size()))); }

    private int outputH() { return Math.max(30, Math.min(64, height / 5)); }

    private int areaH() { return height - outputH() - 14 - (finding ? 18 : 0); }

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
        followError();
        if (pendingJump >= 0) { jumpTo(pendingJump); pendingJump = -1; }
        if (finding) drawFind(g);
        scrollLine = Math.min(scrollLine, maxScroll());
        int ax = areaX(), ay = areaY(), aw = areaW(), ah = areaH();
        Ui.panel(g, ax, ay, aw, ah, 0xFF10131A);
        int lh = lineH();
        float s = es();
        int errLine = errorLine();
        var points = breakpoints();
        g.enableScissor(ax + 1, ay + 1, ax + aw - 1, ay + ah - 1);
        try {
            boolean inBlockComment = blockCommentBefore(scrollLine);
            for (int i = 0; i < visibleLines() + 1 && scrollLine + i < lines.size(); i++) {
                int ln = scrollLine + i;
                int y = ay + 2 + i * lh;
                if (ln == errLine) g.fill(ax + 1, y - 1, ax + aw - 1, y + lh - 1, 0x40FF5D6C);
                if (ln == cl) g.fill(ax + 1, y - 1, ax + aw - 1, y + lh - 1, 0x18FFFFFF);
                drawSelection(g, ln, y, lh);
                String num = String.valueOf(ln + 1);
                int numberColor = ln == cl ? Ui.TEXT : 0xFF555D70;
                if (points.lines().contains(ln + 1))
                    numberColor = points.conditions().containsKey(ln + 1) ? 0xFFFFC45C : 0xFFFF687A;
                drawScaled(g, num, ax + Math.round((GUTTER - 4) * s) - Math.round(Ui.codeWidth(font, num) * s), y, numberColor, s);
                inBlockComment = drawLine(g, lines.get(ln).toString(), textX() - scrollX, y, s, inBlockComment);
            }
            // caret
            if (cl >= scrollLine && cl < scrollLine + visibleLines() + 1 && (System.currentTimeMillis() / 530) % 2 == 0) {
                int cx = colX(cl, cc);
                int cy = ay + 2 + (cl - scrollLine) * lh;
                g.fill(cx, cy - 1, cx + 1, cy + lh - 2, 0xFFFFFFFF);
            }
        } finally { g.disableScissor(); }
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
        try {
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
        } finally { g.disableScissor(); }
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
        try {
            g.pose().translate(x, y);
            g.pose().scale(s, s);
            Ui.code(g, font, text, 0, 0, color);
        } finally { g.pose().popMatrix(); }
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
        x = Math.clamp(x, x0, x0 + width - 4 - w);
        int h = rows * 11 + 4;
        if (y + h > y0 + height - 4) y = areaY() + 2 + (cl - scrollLine) * lineH() - h;
        y = Math.clamp(y, y0, Math.max(y0, y0 + height - h - 12));
        compX = x; compY = y; compW = w; compH = h;
        g.fill(x, y, x + w, y + h, 0xF8141821);
        g.outline(x, y, w, h, Ui.BLUE);
        int textW = w - (bar ? 6 : 0);
        for (int r = 0; r < rows; r++) {
            int i = compTop + r;
            Completion c = shown.get(i);
            int ry = y + 2 + r * 11;
            if (i == selected) g.fill(x + 1, ry - 1, x + textW - 1, ry + 10, 0xFF2B3D66);
            Ui.text(g, font, Ui.fit(font, c.label, textW - 8), x + 4, ry, c.function ? 0xFF61AFEF : 0xFF98C379);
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
        int rows = (h - 4) / 10;
        LuaScript sc = script();
        String summary = errorSummary(sc);
        if (summary != null) {
            Ui.text(g, font, Ui.fit(font, summary, width - 8), x0 + 4, y + 3, Ui.DANGER);
            y += 10;
            rows--;
        }
        var mine = LuaLog.recent(fileName, rows, sc == null ? 0 : sc.logStart);
        for (int i = 0; i < mine.size(); i++) {
            LuaLog.Entry e = mine.get(i);
            int color = switch (e.level()) { case ERROR -> Ui.DANGER; case WARN -> Ui.WARN; default -> 0xFFB8BFCC; };
            Ui.text(g, font, Ui.fit(font, e.time() + "  " + e.text().replace('\n', ' '), width - 8), x0 + 4, y + 3 + i * 10, color);
        }
        if (mine.isEmpty() && summary == null) Ui.text(g, font, Ui.fit(font, "F5 saves and runs. Output appears here.", width - 8), x0 + 4, y + 4, Ui.MUTED);
    }

    static String errorSummary(LuaScript sc) {
        if (sc == null || sc.lastError() == null) return null;
        String message = sc.lastError();
        int end = message.indexOf('\n');
        String summary = end < 0 ? message : message.substring(0, end);
        if (sc.errorLine() < 0) return summary;
        int line = sc.errorLine() + 1;
        String prefix = sc.name + ":" + line + ": ";
        if (summary.startsWith(prefix)) summary = summary.substring(prefix.length());
        return (ScriptTab.isBlockFile(sc.name) ? "Lua line " + line + " (F9)  " : "Line " + line + " (F8)  ") + summary;
    }

    static String statusText(LuaScript s, long count) {
        if (s == null) return "Not run";
        String result = switch (s.status()) {
            case RUNNING -> "Running" + (count > 1 ? " ×" + count : "");
            case ERROR -> "Script failed";
            case CLEARED -> "Cleared";
            case FINISHED -> "Finished";
        };
        if (s.errorKind() == LuaScript.ErrorKind.CALLBACK && s.status() != LuaScript.Status.CLEARED)
            result += " with callback error" + (s.errorCount() > 1 ? " (x" + s.errorCount() + ")" : "");
        if (!s.isRunning() && count > 0) result += " (" + count + " still running)";
        return result;
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        int y = y0 + height - 11;
        LuaScript s = script();
        String state = statusText(s, executions());
        int color = s == null ? Ui.MUTED : switch (s.status()) { case RUNNING -> Ui.ACCENT; case ERROR -> Ui.DANGER; default -> Ui.MUTED; };
        if (s != null && s.isRunning() && s.errorKind() == LuaScript.ErrorKind.CALLBACK) color = Ui.WARN;
        String pos = "Line " + (cl + 1) + ", col " + (cc + 1) + " · " + lines.size() + " lines";
        if (Ui.width(font, state) + Ui.width(font, pos) + 10 > width) pos = "";
        Ui.text(g, font, Ui.fit(font, state, width - 4), x0 + 2, y, color);
        Ui.text(g, font, pos, x0 + width - Ui.width(font, pos) - 2, y, Ui.MUTED);
        int left = Ui.width(font, state) + 10;
        int room = width - Ui.width(font, pos) - left - 12;
        boolean active = System.currentTimeMillis() < statusUntil;
        String msg = active ? status : "Ctrl+F find   Ctrl+H replace   Ctrl+G line   F8 error";
        if (room > 30) Ui.text(g, font, Ui.fit(font, msg, room), x0 + left, y, active ? Ui.ACCENT : Ui.MUTED);
    }

    private int errorLine() {
        LuaScript s = script();
        return s == null ? -1 : s.errorLine();
    }

    void reveal(int line) { pendingJump = line; }

    private void jumpTo(int line) {
        finding = false;
        shown.clear();
        scrollLine = Math.clamp(line - visibleLines() / 2, 0, maxScroll());
        moveCaret(line, 0, false);
    }

    private void drawFind(GuiGraphicsExtractor g) {
        Ui.panel(g, x0, y0, width, 16, 0xFF171E2D);
        String label = goToLine ? "Go to line" : editingValue ? "With" : replacing ? "Replace" : "Find";
        String hint = goToLine ? "Enter to jump" : editingValue ? "Enter replace all   Tab back"
            : replacing ? "Enter replacement" : "Enter next   Shift+Enter previous";
        int x = x0 + 8 + Ui.width(font, label);
        Ui.text(g, font, label, x0 + 4, y0 + 4, Ui.ACCENT);
        int right = x0 + width - 5;
        if (width > 380) {
            right -= Ui.width(font, hint);
            Ui.text(g, font, hint, right, y0 + 4, Ui.MUTED);
            right -= 10;
        }
        right -= Ui.width(font, searchResult);
        Ui.text(g, font, searchResult, right, y0 + 4, searchResult.equals("No matches") ? Ui.WARN : Ui.MUTED);
        String display = Ui.width(font, query) <= right - x - 12 ? query
            : TextLayout.tail(query, right - x - 12, part -> Ui.width(font, part));
        int end = x + Ui.width(font, display);
        if (replaceQuery) g.fill(x, y0 + 2, end, y0 + 13, 0x803D6DCC);
        else if (System.currentTimeMillis() % 1000 < 500) g.fill(end + 1, y0 + 3, end + 2, y0 + 13, Ui.TEXT);
        Ui.text(g, font, display, x, y0 + 4, Ui.TEXT);
    }

    private void beginFind(boolean line) {
        shown.clear();
        int[] range = selection();
        String selectedText = range != null && range[0] == range[2] && range[3] - range[1] <= 160 ? selectedText() : "";
        finding = true;
        replacing = editingValue = false;
        replacement = "";
        goToLine = line;
        searchLine = range == null ? cl : range[0];
        searchCol = range == null ? cc : range[1];
        query = line ? "" : selectedText.isEmpty() ? lastQuery : selectedText;
        replaceQuery = !query.isEmpty();
        refreshFind();
    }

    private void refreshFind() {
        searchResult = "";
        if (editingValue) return;
        if (goToLine) {
            searchResult = "1 - " + lines.size();
        } else if (query.isEmpty()) {
            moveCaret(searchLine, searchCol, false);
        } else {
            lastQuery = query;
            find(0);
        }
    }

    private void find(int direction) {
        if (lastQuery.isEmpty()) { beginFind(false); return; }
        int[] range = selection();
        int row = direction == 0 ? searchLine : range == null ? cl : range[0];
        int col = direction == 0 ? searchCol : range == null ? cc : range[1];
        var match = EditorSearch.find(lines, lastQuery, row, col, direction);
        if (match == null) {
            searchResult = "No matches";
            if (finding) moveCaret(searchLine, searchCol, false);
        } else {
            searchResult = match.ordinal() + " / " + match.count();
            moveCaret(match.line(), match.column(), false);
            moveCaret(match.line(), match.column() + lastQuery.length(), true);
        }
        if (!finding) flash(searchResult);
    }

    private void typeQuery(String value) {
        if (goToLine) value = value.replaceAll("[^0-9]", "");
        if (value.isEmpty()) return;
        String next = replaceQuery ? value : query + value;
        int cap = goToLine ? 9 : 160;
        if (next.length() > cap) {
            searchResult = "Limit " + cap + " characters";
            return;
        }
        replaceQuery = false;
        query = next;
        refreshFind();
    }

    private void replaceField(boolean apply) {
        if (searchResult.startsWith("Limit ")) return;
        if (!editingValue) {
            if (query.isEmpty() || searchResult.equals("No matches")) return;
            needle = query;
            query = replacement;
            editingValue = true;
            replaceQuery = !query.isEmpty();
        } else if (!apply) {
            replacement = query;
            query = needle;
            editingValue = false;
            replaceQuery = true;
            refreshFind();
        } else {
            try {
                var result = EditorSearch.replaceAll(text(), needle, query);
                if (result.count() > 0) {
                    snapshot(false);
                    setText(result.text());
                    modified = true;
                    moveCaret(cl, Math.min(cc, lines.get(cl).length()), false);
                }
                finding = false;
                flash("Replaced " + result.count() + " matches (Ctrl+Z to undo)");
            } catch (IllegalArgumentException ex) { searchResult = ex.getMessage(); }
        }
    }

    private void findKey(KeyEvent event) {
        int key = event.key();
        boolean ctrl = event.hasControlDown();
        if (key == InputConstants.KEY_ESCAPE) finding = false;
        else if (replacing && (key == InputConstants.KEY_TAB || key == InputConstants.KEY_RETURN
            || key == InputConstants.KEY_NUMPADENTER)) replaceField(key != InputConstants.KEY_TAB);
        else if (ctrl && key == InputConstants.KEY_A) replaceQuery = true;
        else if (ctrl && key == InputConstants.KEY_C) mc.keyboardHandler.setClipboard(query);
        else if (ctrl && key == InputConstants.KEY_V) typeQuery(mc.keyboardHandler.getClipboard().lines().findFirst().orElse(""));
        else if (key == InputConstants.KEY_BACKSPACE) {
            if (replaceQuery || ctrl) query = "";
            else if (!query.isEmpty()) query = query.substring(0, query.offsetByCodePoints(query.length(), -1));
            replaceQuery = false;
            refreshFind();
        } else if (!editingValue && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_F3)
                   && !query.isEmpty()) {
            if (!goToLine) find(event.hasShiftDown() ? -1 : 1);
            else {
                int n = Integer.parseInt(query);
                if (n >= 1 && n <= lines.size()) jumpTo(n - 1);
                else { replaceQuery = true; searchResult = "Outside file"; }
            }
        }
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

    private Debugger.Points breakpoints() {
        var current = Debugger.points(fileName);
        if (savedPoints != current) {
            savedPoints = draft = current;
            lastEditTime = 0;
        }
        return draft;
    }

    private Snapshot capture() { return new Snapshot(text(), cl, cc, breakpoints()); }

    private void snapshot(boolean typing) {
        breakpoints();
        long now = System.currentTimeMillis();
        if (typing && now - lastEditTime < 800 && !undo.isEmpty()) { lastEditTime = now; return; }
        lastEditTime = typing ? now : 0;
        undo.push(capture());
        // Snapshots contain the whole file. Bound their combined size on large tabs.
        int maxSnapshots = Math.clamp(4_000_000 / Math.max(1, undo.getFirst().text.length()), 2, 200);
        while (undo.size() > maxSnapshots) undo.removeLast();
        redo.clear();
    }

    private void undoEdit(boolean forward) {
        var from = forward ? redo : undo;
        if (from.isEmpty()) return;
        (forward ? undo : redo).push(capture());
        Snapshot st = from.pop();
        setText(st.text);
        cl = st.line;
        cc = st.column;
        if (draft.history() == st.points.history()) draft = st.points;
        al = -1;
        lastEditTime = 0;
        modified = true;
        shown.clear();
        ensureVisible();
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
        replace(s[0], s[1], s[2], s[3], "");
        return true;
    }

    private void insert(String t) {
        int[] s = selection();
        if (s == null) replace(cl, cc, cl, cc, t);
        else replace(s[0], s[1], s[2], s[3], t);
    }

    /** One edit, including paste over a selection. Keep the condition attached to the surviving code. */
    private void replace(int start, int left, int end, int right, String text) {
        String[] parts = text.split("\n", -1);
        StringBuilder first = lines.get(start);
        String tail = lines.get(end).substring(right);
        if (start != end || parts.length > 1) {
            boolean prefix = !first.substring(0, left).isBlank();
            boolean suffix = start == end || right == 0 || !tail.isBlank();
            draft = breakpoints().edit(start + 1, end + 1, parts.length - 1, prefix, suffix);
        }
        first.setLength(left);
        first.append(parts[0]);
        if (end > start) lines.subList(start + 1, end + 1).clear();
        cl = start;
        for (int i = 1; i < parts.length; i++) lines.add(++cl, new StringBuilder(parts[i]));
        cc = lines.get(cl).length();
        lines.get(cl).append(tail);
        al = -1;
        modified = true;
    }

    private void cutLine() {
        draft = breakpoints().edit(cl + 1, cl + 2, 0, false, true);
        if (lines.size() > 1) lines.remove(cl); else lines.get(0).setLength(0);
        moveCaret(cl, 0, false);
        modified = true;
    }

    private void duplicateLine() {
        draft = breakpoints().edit(cl + 1, cl + 1, 1, true, false);
        lines.add(cl + 1, new StringBuilder(lines.get(cl)));
        moveCaret(cl + 1, cc, false);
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
        if (readFailed) { flash("Cannot overwrite an unreadable file. Reopen it first."); return false; }
        try {
            var points = breakpoints();
            ScriptManager.disk().write(fileName, text().replace("\n", lineEnding), false);
            Debugger.publish(fileName, savedPoints, points);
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
    void run() { run(false); }

    private void run(boolean profile) {
        if (!save()) return;
        finding = false;
        shown.clear();
        try {
            LuaScript s = ScriptManager.execute(fileName, profile);
            flash(profile ? "Profiling. F7 prints timings to F9" : "Saved and executed " + fileName);
            followExecution = s.execution;
            runLine = cl;
            runColumn = cc;
            followError();
        } catch (RuntimeException e) {
            flash("Could not execute: " + e.getMessage());
        }
    }

    /** Syntax errors are immediate. The body runs on the next tick, possibly after a wait(). */
    private void followError() {
        if (followExecution < 0) return;
        LuaScript sc = script();
        if (sc == null || sc.execution != followExecution || modified || finding || pendingJump >= 0
            || cl != runLine || cc != runColumn || System.currentTimeMillis() >= statusUntil) {
            followExecution = -1;
            return;
        }
        if (sc.isRunning()) return;
        followExecution = -1;
        if (sc.status() != LuaScript.Status.ERROR) return;
        statusUntil = 0;
        if (sc.errorLine() >= 0) jumpTo(sc.errorLine());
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
        cc = TextLayout.caret(lines.get(cl), col);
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
        if (key == InputConstants.KEY_F7) { flash(profileReport()); return true; }
        if (ctrl && (key == InputConstants.KEY_F || key == InputConstants.KEY_G || key == InputConstants.KEY_H)) {
            beginFind(key == InputConstants.KEY_G);
            replacing = key == InputConstants.KEY_H;
            return true;
        }
        if (key == InputConstants.KEY_F8) {
            if (errorLine() >= 0) jumpTo(errorLine()); else flash("No error location for this file");
            return true;
        }
        if (finding) { findKey(e); return true; }
        if (key == InputConstants.KEY_F3) { shown.clear(); find(shift ? -1 : 1); return true; }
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
        if (key == InputConstants.KEY_F5 || (ctrl && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER))) { run(shift && key == InputConstants.KEY_F5); return true; }
        if (ctrl) {
            switch (key) {
                case InputConstants.KEY_S -> { save(); return true; }
                case InputConstants.KEY_A -> { al = 0; ac = 0; cl = lines.size() - 1; cc = lines.get(cl).length(); return true; }
                case InputConstants.KEY_C -> { if (selection() != null) mc.keyboardHandler.setClipboard(selectedText()); return true; }
                case InputConstants.KEY_X -> {
                    if (selection() != null) { snapshot(false); mc.keyboardHandler.setClipboard(selectedText()); deleteSelection(); }
                    else { snapshot(false); mc.keyboardHandler.setClipboard(lines.get(cl) + "\n"); cutLine(); }
                    return true;
                }
                case InputConstants.KEY_V -> {
                    snapshot(false);
                    insert(mc.keyboardHandler.getClipboard().replace("\r\n", "\n").replace("\r", "\n").replace("\t", tab()));
                    ensureVisible();
                    return true;
                }
                case InputConstants.KEY_Z -> { undoEdit(shift); return true; }
                case InputConstants.KEY_Y -> { undoEdit(true); return true; }
                case InputConstants.KEY_D -> { snapshot(false); duplicateLine(); return true; }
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
                else if (cc > 0) moveCaret(cl, lines.get(cl).offsetByCodePoints(cc, -1), shift); else if (cl > 0) moveCaret(cl - 1, Integer.MAX_VALUE, shift);
                shown.clear();
                return true;
            }
            case InputConstants.KEY_RIGHT -> {
                if (!shift && selection() != null) { int[] s = selection(); moveCaret(s[2], s[3], false); }
                else if (cc < lines.get(cl).length()) moveCaret(cl, lines.get(cl).offsetByCodePoints(cc, 1), shift); else if (cl < lines.size() - 1) moveCaret(cl + 1, 0, shift);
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
                        int n = cc - lines.get(cl).offsetByCodePoints(cc, -1);
                        if (before.isBlank() && before.length() >= tab().length()) n = ((before.length() - 1) % tab().length()) + 1;
                        lines.get(cl).delete(cc - n, cc);
                        cc -= n;
                    } else if (cl > 0) {
                        replace(cl - 1, lines.get(cl - 1).length(), cl, 0, "");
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
                    if (cc < lines.get(cl).length()) lines.get(cl).delete(cc, lines.get(cl).offsetByCodePoints(cc, 1));
                    else if (cl < lines.size() - 1) replace(cl, cc, cl + 1, 0, "");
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
        if (finding) { typeQuery(s); return true; }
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
            int next = l.offsetByCodePoints(col, 1);
            float mid = textX() - scrollX + (Ui.codeWidth(font, l.substring(0, col)) + Ui.codeWidth(font, l.substring(col, next)) / 2f) * s;
            if (mx < mid) break;
            col = next;
        }
        return new int[]{line, col};
    }

    boolean mouseClicked(MouseButtonEvent e) {
        double mx = e.x(), my = e.y();
        if (errorLine() >= 0 && Ui.inside(mx, my, x0, areaY() + areaH() + 2, width, 11)) {
            jumpTo(errorLine());
            return true;
        }
        if (finding && Ui.inside(mx, my, x0, y0, width, 18)) { replaceQuery = true; return true; }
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
            finding = false;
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
}
