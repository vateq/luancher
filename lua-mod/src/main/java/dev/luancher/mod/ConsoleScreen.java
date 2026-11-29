package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** F9 console: script output, errors with file:line, and a Lua prompt with history. */
public final class ConsoleScreen extends ScaledScreen {
    private static final List<String> HISTORY = new ArrayList<>();
    private static boolean errorsOnly;

    private final Screen parent;
    private String input = "";
    private int historyIndex = -1;
    private int scroll; // lines from the bottom
    private record Line(String text, String plain, int color) {}
    /** Text selection in the log: line index and column in the line's plain text. selLine < 0 means none. */
    private int selLine = -1, selCol, curLine, curCol;
    private boolean selecting;
    private List<Line> lines = new ArrayList<>();
    private int builtVersion = -1;
    private int builtWidth = -1;
    private boolean builtFilter;

    public ConsoleScreen(Screen parent) {
        super(Component.literal("Luancher: Lua console"));
        this.parent = parent;
    }

    @Override
    protected boolean wantsTextInput() { return true; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, 0xB0080A0F);
    }

    private int logLeft() { return 10; }
    private int logTop() { return 32; }
    private int logWidth() { return width - 20; }
    private int logBottom() { return height - 30; }
    private int visibleLines() { return (logBottom() - logTop() - 8) / 10; }

    private void rebuild() {
        int w = logWidth() - 12;
        if (builtVersion == LuaLog.version() && builtWidth == w && builtFilter == errorsOnly) return;
        builtVersion = LuaLog.version();
        builtWidth = w;
        builtFilter = errorsOnly;
        List<Line> out = new ArrayList<>();
        for (LuaLog.Entry e : LuaLog.snapshot()) {
            if (errorsOnly && e.level() != LuaLog.Level.ERROR) continue;
            int color = switch (e.level()) {
                case ERROR -> Ui.DANGER;
                case WARN -> Ui.WARN;
                case INPUT -> Ui.BLUE;
                default -> Ui.TEXT;
            };
            String prefix = e.level() == LuaLog.Level.INPUT ? "" : "§8" + e.time() + " §7[" + e.source() + "]§r ";
            for (String seq : Ui.wrap(font, prefix + e.text(), w)) out.add(new Line(seq, seq.replaceAll("§.", ""), color));
        }
        if (out.size() != lines.size()) selLine = -1;
        lines = out;
    }

    // ------------------------------------------------------------------ selection

    private int firstShown() {
        int end = lines.size() - scroll;
        return Math.max(0, end - visibleLines());
    }

    private int lineY(int i) {
        int end = lines.size() - scroll;
        int start = firstShown();
        return logBottom() - 6 - (end - start) * 10 + (i - start) * 10;
    }

    /** {line, column} under the mouse, clamped to the log. */
    private int[] hit(double mx, double my) {
        if (lines.isEmpty()) return new int[]{0, 0};
        int end = lines.size() - scroll;
        int start = firstShown();
        int i = start + (int) Math.floor((my - lineY(start)) / 10.0);
        i = Math.max(start, Math.min(end - 1, i));
        String t = lines.get(i).plain();
        int x = (int) mx - (logLeft() + 6), col = 0;
        while (col < t.length() && Ui.width(font, t.substring(0, col + 1)) - Ui.width(font, t.substring(col, col + 1)) / 2 <= x) col++;
        return new int[]{i, col};
    }

    private boolean hasSelection() { return selLine >= 0 && (selLine != curLine || selCol != curCol); }

    private String selectedText() {
        if (!hasSelection()) return "";
        int l1 = selLine, c1 = selCol, l2 = curLine, c2 = curCol;
        if (l1 > l2 || (l1 == l2 && c1 > c2)) { int t = l1; l1 = l2; l2 = t; t = c1; c1 = c2; c2 = t; }
        StringBuilder b = new StringBuilder();
        for (int i = l1; i <= l2 && i < lines.size(); i++) {
            String t = lines.get(i).plain();
            int a = i == l1 ? Math.min(c1, t.length()) : 0, z = i == l2 ? Math.min(c2, t.length()) : t.length();
            if (i > l1) b.append("\n");
            b.append(t, a, Math.max(a, z));
        }
        return b.toString();
    }

    private void drawSelection(GuiGraphicsExtractor g, int start, int end) {
        if (!hasSelection()) return;
        int l1 = selLine, c1 = selCol, l2 = curLine, c2 = curCol;
        if (l1 > l2 || (l1 == l2 && c1 > c2)) { int t = l1; l1 = l2; l2 = t; t = c1; c1 = c2; c2 = t; }
        for (int i = Math.max(l1, start); i <= Math.min(l2, end - 1); i++) {
            String t = lines.get(i).plain();
            int a = i == l1 ? Math.min(c1, t.length()) : 0, z = i == l2 ? Math.min(c2, t.length()) : t.length();
            int x1 = logLeft() + 6 + Ui.width(font, t.substring(0, a));
            int x2 = logLeft() + 6 + Ui.width(font, t.substring(0, z)) + (i == l2 ? 0 : 3);
            int y = lineY(i);
            g.fill(x1, y - 1, Math.max(x1 + 1, x2), y + 9, 0x803D6DCC);
        }
    }

    private void copySelection() {
        String t = selectedText();
        if (t.isEmpty()) return;
        minecraft.keyboardHandler.setClipboard(t);
        LuaLog.info("console", "Copied " + t.length() + " characters");
    }

    @Override
    protected void render(GuiGraphicsExtractor g, int mx, int my, float delta) {
        rebuild();
        Ui.text(g, font, "Lua console", 12, 11, Ui.TEXT);
        String stats = ScriptManager.runningCount() + " running  ·  End = Reset";
        Ui.text(g, font, stats, 12 + Ui.width(font, "Lua console") + 12, 11, Ui.MUTED);

        int bx = width - 10;
        for (String label : new String[]{"Close", "Copy", "Clear", errorsOnly ? "All" : "Errors only"}) {
            int w = Ui.width(font, label) + 14;
            bx -= w;
            Ui.button(g, font, bx, 7, w, 16, label, Ui.inside(mx, my, bx, 7, w, 16), label.equals("Errors only") && errorsOnly ? Ui.BLUE : 0);
            bx -= 4;
        }

        Ui.panel(g, logLeft(), logTop(), logWidth(), logBottom() - logTop(), 0xE00C0E14);
        int visible = visibleLines();
        int maxScroll = Math.max(0, lines.size() - visible);
        scroll = Math.min(scroll, maxScroll);
        int end = lines.size() - scroll;
        int start = Math.max(0, end - visible);
        int y = logBottom() - 6 - (end - start) * 10;
        drawSelection(g, start, end);
        for (int i = start; i < end; i++) {
            Ui.sharp(g, font, lines.get(i).text(), logLeft() + 6, y, lines.get(i).color(), false);
            y += 10;
        }
        if (lines.isEmpty()) Ui.text(g, font, "Nothing here yet. Type Lua below, e.g. print(Services.PlayerService.GetPosition())", logLeft() + 6, logTop() + 6, Ui.MUTED);
        if (scroll > 0) {
            String s = "↓ " + scroll + " newer lines";
            Ui.text(g, font, s, logLeft() + logWidth() - Ui.width(font, s) - 8, logBottom() - 14, Ui.WARN);
        }

        int iy = height - 24;
        g.fill(10, iy, width - 10, iy + 16, 0xFF10131A);
        g.outline(10, iy, width - 20, 16, Ui.BLUE);
        Ui.text(g, font, ">", 15, iy + 4, Ui.ACCENT);
        String shown = input;
        while (Ui.width(font, shown) > width - 46 && !shown.isEmpty()) shown = shown.substring(1);
        Ui.text(g, font, shown, 25, iy + 4, Ui.TEXT);
        if ((System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = 25 + Ui.width(font, shown);
            g.fill(cx, iy + 3, cx + 1, iy + 13, Ui.TEXT);
        }
        if (input.isEmpty()) Ui.text(g, font, "Lua command… (↑/↓ history, Enter runs · drag over the log to select, Ctrl+C copies)", 25, iy + 4, Ui.MUTED);
    }

    @Override
    protected boolean onMouseClicked(MouseButtonEvent e, boolean dbl) {
        double mx = e.x(), my = e.y();
        int bx = width - 10;
        for (String label : new String[]{"Close", "Copy", "Clear", errorsOnly ? "All" : "Errors only"}) {
            int w = Ui.width(font, label) + 14;
            bx -= w;
            if (Ui.inside(mx, my, bx, 7, w, 16)) {
                switch (label) {
                    case "Close" -> onClose();
                    case "Copy" -> {
                        if (hasSelection()) { copySelection(); return true; }
                        String text = LuaLog.snapshot().stream()
                            .filter(en -> !errorsOnly || en.level() == LuaLog.Level.ERROR)
                            .map(en -> en.time() + " [" + en.source() + "] " + en.text())
                            .collect(Collectors.joining("\n"));
                        minecraft.keyboardHandler.setClipboard(text);
                        LuaLog.info("console", "Logs copied to the clipboard");
                    }
                    case "Clear" -> LuaLog.clear();
                    default -> errorsOnly = !errorsOnly;
                }
                return true;
            }
            bx -= 4;
        }
        if (e.button() == 0 && Ui.inside(mx, my, logLeft(), logTop(), logWidth(), logBottom() - logTop()) && !lines.isEmpty()) {
            int[] h = hit(mx, my);
            if (dbl) {
                // double click selects the whole line
                selLine = h[0]; selCol = 0; curLine = h[0]; curCol = lines.get(h[0]).plain().length();
                selecting = false;
                return true;
            }
            selLine = h[0]; selCol = h[1]; curLine = h[0]; curCol = h[1];
            selecting = true;
            return true;
        }
        if (e.button() == 0) selLine = -1;
        return super.onMouseClicked(e, dbl);
    }

    @Override
    protected boolean onMouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (!selecting) return false;
        if (e.y() < logTop()) scroll = Math.min(Math.max(0, lines.size() - visibleLines()), scroll + 1);
        else if (e.y() > logBottom()) scroll = Math.max(0, scroll - 1);
        int[] h = hit(e.x(), e.y());
        curLine = h[0]; curCol = h[1];
        return true;
    }

    @Override
    protected boolean onMouseReleased(MouseButtonEvent e) {
        selecting = false;
        return false;
    }

    @Override
    protected boolean onMouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, scroll + (int) Math.signum(sy) * 3);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (key == InputConstants.KEY_RETURN) {
            String code = input.trim();
            if (!code.isEmpty()) {
                HISTORY.remove(code);
                HISTORY.add(code);
                if (HISTORY.size() > 100) HISTORY.removeFirst();
                LuaLog.add(LuaLog.Level.INPUT, "console", "> " + code);
                LuancherApi.chatRun = false;
                ScriptManager.console().eval(code);
            }
            input = "";
            historyIndex = -1;
            scroll = 0;
            return true;
        }
        if (key == InputConstants.KEY_BACKSPACE) {
            if (!input.isEmpty()) input = input.substring(0, input.offsetByCodePoints(input.length(), -1));
            return true;
        }
        if (key == InputConstants.KEY_UP && !HISTORY.isEmpty()) {
            historyIndex = historyIndex < 0 ? HISTORY.size() - 1 : Math.max(0, historyIndex - 1);
            input = HISTORY.get(historyIndex);
            return true;
        }
        if (key == InputConstants.KEY_DOWN && historyIndex >= 0) {
            historyIndex++;
            if (historyIndex >= HISTORY.size()) { historyIndex = -1; input = ""; } else input = HISTORY.get(historyIndex);
            return true;
        }
        if (key == InputConstants.KEY_PAGEUP) { scroll += visibleLines() - 1; return true; }
        if (key == InputConstants.KEY_PAGEDOWN) { scroll = Math.max(0, scroll - visibleLines() + 1); return true; }
        if (key == InputConstants.KEY_END && input.isEmpty()) { ScriptManager.clear(); return true; }
        if (LuancherMod.openConsole.matches(e) && input.isEmpty()) { onClose(); return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_C && hasSelection()) { copySelection(); return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_A && input.isEmpty() && !lines.isEmpty()) {
            selLine = 0; selCol = 0; curLine = lines.size() - 1; curCol = lines.get(curLine).plain().length();
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && hasSelection()) { selLine = -1; return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_V) {
            String clip = minecraft.keyboardHandler.getClipboard().replace("\r", "").replace("\n", " ");
            input = (input + clip).substring(0, Math.min(1000, input.length() + clip.length()));
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (e.isAllowedChatCharacter() && input.length() < 1000) {
            input += e.codepointAsString();
            return true;
        }
        return super.charTyped(e);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
