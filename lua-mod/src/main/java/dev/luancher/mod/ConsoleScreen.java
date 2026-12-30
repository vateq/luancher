package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** F9 console: script output, errors with file:line, and a Lua prompt with history. */
public final class ConsoleScreen extends ScaledScreen {
    @Override ScreenLayout.Panel panel() { return ScreenLayout.Panel.CONSOLE; }

    private static final List<String> HISTORY = new ArrayList<>();
    private static boolean errorsOnly;

    private final Screen parent;
    private String input = "";
    private int historyIndex = -1;
    private String draft = "";
    private int cursor, firstChar;
    private int scroll; // lines from the bottom
    private record Line(String text, String plain, int color, String source, int line) {}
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
    private int visibleLines() { return Math.max(1, (logBottom() - logTop() - 8) / 10); }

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
            int sourceLine = e.level() == LuaLog.Level.ERROR ? LuaScript.sourceLine(e.source(), e.text()) : -1;
            String text = e.text();
            int stack = text.indexOf("\nstack traceback:");
            if (e.level() == LuaLog.Level.ERROR && stack >= 0) {
                text = text.substring(0, stack);
                if (sourceLine >= 0 && LuaScript.sourceLine(e.source(), text) < 0)
                    text = e.source() + ":" + (sourceLine + 1) + ": " + text;
            }
            for (String seq : Ui.wrap(font, prefix + text, w))
                out.add(new Line(seq, seq.replaceAll("§.", ""), color, e.source(), sourceLine));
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
        scroll = Math.clamp(scroll, 0, Math.max(0, lines.size() - visibleLines()));
        int end = lines.size() - scroll;
        int start = firstShown();
        int i = start + (int) Math.floor((my - lineY(start)) / 10.0);
        i = Math.max(start, Math.min(end - 1, i));
        String t = lines.get(i).plain();
        int x = (int) mx - (logLeft() + 6), col = 0;
        while (col < t.length()) {
            int next = t.offsetByCodePoints(col, 1);
            if (Ui.width(font, t.substring(0, next)) - Ui.width(font, t.substring(col, next)) / 2 > x) break;
            col = next;
        }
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
        int bx = width - 10;
        for (String label : new String[]{"Close", "Copy", "Clear log", errorsOnly ? "All" : "Errors only"}) {
            int w = Ui.width(font, label) + 14;
            bx -= w;
            Ui.button(g, font, bx, 7, w, 16, label, Ui.inside(mx, my, bx, 7, w, 16), label.equals("Errors only") && errorsOnly ? Ui.BLUE : 0);
            bx -= 4;
        }

        int sx = 24 + Ui.width(font, "Lua console");
        long dropped = ScriptManager.droppedEvents();
        String stats = (dropped > 0 ? dropped + " events dropped  \u00b7  " : "")
            + ScriptManager.runningCount() + " running  \u00b7  End = stop all";
        if (bx - sx > 12) Ui.text(g, font, Ui.fit(font, stats, bx - sx), sx, 11, dropped > 0 ? Ui.WARN : Ui.MUTED);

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
        if (lines.isEmpty()) Ui.text(g, font, Ui.fit(font, "Nothing here yet. Type Lua below, e.g. print(Services.PlayerService.GetPosition())", logWidth() - 12), logLeft() + 6, logTop() + 6, Ui.MUTED);
        if (scroll > 0) {
            String s = "↓ " + scroll + " newer lines";
            Ui.text(g, font, s, logLeft() + logWidth() - Ui.width(font, s) - 8, logBottom() - 14, Ui.WARN);
        }

        int iy = height - 24;
        g.fill(10, iy, width - 10, iy + 16, 0xFF10131A);
        g.outline(10, iy, width - 20, 16, Ui.BLUE);
        Ui.text(g, font, ">", 15, iy + 4, Ui.ACCENT);
        firstChar = Math.min(firstChar, cursor);
        while (firstChar < cursor && Ui.width(font, input.substring(firstChar, cursor)) > width - 46)
            firstChar = input.offsetByCodePoints(firstChar, 1);
        while (firstChar > 0) {
            int previous = input.offsetByCodePoints(firstChar, -1);
            if (Ui.width(font, input.substring(previous, cursor)) > width - 46) break;
            firstChar = previous;
        }
        g.enableScissor(24, iy, width - 13, iy + 16);
        try {
            Ui.text(g, font, input.substring(firstChar), 25, iy + 4, Ui.TEXT);
        } finally { g.disableScissor(); }
        if ((System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = 25 + Ui.width(font, input.substring(firstChar, cursor));
            g.fill(cx, iy + 3, cx + 1, iy + 13, Ui.TEXT);
        }
        if (input.isEmpty()) Ui.text(g, font, Ui.fit(font, "Lua or :selftest (Enter to run, Up/Down for history, Ctrl+click an error to open it)", width - 42), 25, iy + 4, Ui.MUTED);
    }

    @Override
    protected boolean onMouseClicked(MouseButtonEvent e, boolean dbl) {
        double mx = e.x(), my = e.y();
        if (!Ui.isLeft(e)) return super.onMouseClicked(e, dbl);
        int bx = width - 10;
        for (String label : new String[]{"Close", "Copy", "Clear log", errorsOnly ? "All" : "Errors only"}) {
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
                    case "Clear log" -> LuaLog.clear();
                    default -> errorsOnly = !errorsOnly;
                }
                return true;
            }
            bx -= 4;
        }
        if (Ui.inside(mx, my, logLeft(), logTop(), logWidth(), logBottom() - logTop()) && !lines.isEmpty()) {
            int[] h = hit(mx, my);
            Line clicked = lines.get(h[0]);
            if (e.hasControlDown() && clicked.line() >= 0 && my >= lineY(h[0]) - 1 && my < lineY(h[0]) + 9) {
                if (parent instanceof ScriptsScreen) minecraft.gui.setScreen(parent);
                if (ScriptsScreen.openError(clicked.source(), clicked.line())) return true;
                if (parent instanceof ScriptsScreen) minecraft.gui.setScreen(this);
            }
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
        selLine = -1;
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
        scroll = ScreenLayout.scroll(scroll, (int) Math.signum(sy) * 3, lines.size(), visibleLines());
        return true;
    }

    private void replaceInput(String text) {
        input = text;
        cursor = input.length();
        firstChar = 0;
    }

    private void insertInput(String text) {
        int length = Math.min(1000 - input.length(), text.length());
        if (length > 0 && Character.isHighSurrogate(text.charAt(length - 1))) length--;
        if (length == 0) return;
        input = input.substring(0, cursor) + text.substring(0, length) + input.substring(cursor);
        cursor += length;
    }

    @Override
    protected boolean onKeyPressed(KeyEvent e) {
        int key = e.key();
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            String code = input.trim();
            if (code.equals(":selftest")) {
                if (ClientFeature.SELF_TEST.disabled()) LuaLog.local(LuaLog.Level.WARN, "SelfTest", "Disabled until Clear.");
                else ClientFeature.SELF_TEST.run(() -> SelfTest.request(Minecraft.getInstance()));
            } else if (!code.isEmpty()) {
                HISTORY.remove(code);
                HISTORY.add(code);
                if (HISTORY.size() > 100) HISTORY.removeFirst();
                LuaLog.add(LuaLog.Level.INPUT, "console", "> " + code);
                LuancherApi.chatRun = false;
                ScriptManager.console().eval(code);
            }
            replaceInput("");
            historyIndex = -1;
            scroll = 0;
            return true;
        }
        if (key == InputConstants.KEY_HOME) { cursor = 0; return true; }
        if (key == InputConstants.KEY_END) { cursor = input.length(); return true; }
        if (key == InputConstants.KEY_LEFT && cursor > 0) { cursor = input.offsetByCodePoints(cursor, -1); return true; }
        if (key == InputConstants.KEY_RIGHT && cursor < input.length()) { cursor = input.offsetByCodePoints(cursor, 1); return true; }
        if (key == InputConstants.KEY_DELETE && cursor < input.length()) {
            input = input.substring(0, cursor) + input.substring(input.offsetByCodePoints(cursor, 1));
            return true;
        }
        if (key == InputConstants.KEY_BACKSPACE) {
            if (cursor > 0) {
                int previous = input.offsetByCodePoints(cursor, -1);
                input = input.substring(0, previous) + input.substring(cursor);
                cursor = previous;
            }
            return true;
        }
        if (key == InputConstants.KEY_UP && !HISTORY.isEmpty()) {
            if (historyIndex < 0) draft = input;
            historyIndex = historyIndex < 0 ? HISTORY.size() - 1 : Math.max(0, historyIndex - 1);
            replaceInput(HISTORY.get(historyIndex));
            return true;
        }
        if (key == InputConstants.KEY_DOWN && historyIndex >= 0) {
            historyIndex++;
            if (historyIndex >= HISTORY.size()) { historyIndex = -1; replaceInput(draft); } else replaceInput(HISTORY.get(historyIndex));
            return true;
        }
        if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) {
            int step = Math.max(1, visibleLines() - 1);
            scroll = ScreenLayout.scroll(scroll, key == InputConstants.KEY_PAGEUP ? step : -step, lines.size(), visibleLines());
            return true;
        }
        if (LuancherMod.openConsole != null && LuancherMod.openConsole.matches(e) && input.isEmpty()) { onClose(); return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_C && hasSelection()) { copySelection(); return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_A && input.isEmpty() && !lines.isEmpty()) {
            selLine = 0; selCol = 0; curLine = lines.size() - 1; curCol = lines.get(curLine).plain().length();
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && hasSelection()) { selLine = -1; return true; }
        if (e.hasControlDown() && key == InputConstants.KEY_V) {
            String clip = minecraft.keyboardHandler.getClipboard().replace("\r", "").replace("\n", " ");
            insertInput(clip);
            return true;
        }
        return super.onKeyPressed(e);
    }

    @Override
    protected boolean onCharTyped(CharacterEvent e) {
        if (e.isAllowedChatCharacter() && input.length() < 1000) {
            insertInput(e.codepointAsString());
            return true;
        }
        return super.onCharTyped(e);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
