package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Right Shift workspace: a file tree with folders on the left (click a file to open it, drag to move it),
 * and the code editor in tabs on the right with Execute / Clear / Save for the open file.
 * Windows created by the old Lua `gui` library are drawn on top. Open tabs survive closing the panel.
 */
public final class ScriptsScreen extends ScaledScreen {
    private static final int SIDE_W = 172, ROW = 12, TAB_H = 14, BAR_H = 18, TITLE_H = 14, PAD = 6;

    // Workspace state kept between openings of the panel.
    private static final List<ScriptTab> TABS = new ArrayList<>();
    private static int activeTab = -1;
    private static final Set<String> EXPANDED = new HashSet<>();
    private static String selected = "";

    private final Screen parent;
    private int treeScroll;
    private final List<Node> nodes = new ArrayList<>();

    // Typing a name in the tree (new file, new folder, rename), like VS Code. null = not typing.
    private NameEdit edit;
    private String editError = "";
    private static final String NEW_ROW = "\u0000new";
    private long confirmDeleteUntil;

    // Dragging a tree entry onto a folder.
    private Node dragNode;
    private double dragStartX, dragStartY;
    private boolean dragMoved;
    private String flash = "";
    private long flashUntil;

    // Legacy gui.window support.
    private ScriptGui.Window dragging;
    private int dragDX, dragDY;
    private ScriptGui.Widget activeSlider;
    private ScriptGui.Widget focusedText;

    private record Node(String path, String name, boolean folder, int depth) {
        boolean system() { return folder && ScriptManager.isSystemFolder(path); }
    }

    // Right-click menu of the file tree.
    private record MenuItem(String label, Runnable action, boolean danger) {}
    private final List<MenuItem> menu = new ArrayList<>();
    private int menuX, menuY;
    private static final int MENU_W = 116, MENU_ROW = 13;

    // Language switch (top right of the editor): mBlock / mLua / mPy translates the open script, like in the launcher.
    private static final String[] LANGS = {"blocks", "lua", "python"};
    private static final String[] LANG_LABELS = {"mBlock", "mLua", "mPy"};
    private static final String[] LANG_NAMES = {"blocks", "Lua", "Python"};
    private static final String[] LANG_EXT = {".block", ".lua", ".py"};
    private static final String[] M_EXT = {".mblock", ".mlua", ".mpy"};
    private java.util.concurrent.CompletableFuture<String> translating;
    private ScriptTab translatingTab;
    private int translatingTo;
    private String translatingFrom, translatingTarget;
    private boolean replacing;
    private String confirmReplace = "";
    private long confirmReplaceUntil;

    static int langOf(String name) {
        int k = ScriptKinds.kind(name);
        return k == ScriptKinds.NONE ? 1 : k;
    }

    private int langX(int i) { return width - 4 - (3 - i) * 42; }

    private ScriptsScreen(Screen parent) {
        super(Component.literal("Luancher: Lua scripts"));
        this.parent = parent;
    }

    public static void open() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof ScriptsScreen)) mc.gui.setScreen(new ScriptsScreen(mc.gui.screen()));
    }

    /** F9 only links back to a known script, never to an arbitrary path printed in a log message. */
    static boolean openError(String rel, int line) {
        if (line < 0 || !ScriptManager.files().contains(rel) || ScriptTab.isBlockFile(rel)) return false;
        openFile(rel);
        if (TABS.get(activeTab) instanceof CodeEditor editor) editor.reveal(line);
        return true;
    }

    /** Opens a file in a tab (or focuses its tab) and shows the workspace. */
    static void openFile(String rel) {
        for (int i = 0; i < TABS.size(); i++) if (TABS.get(i).fileName.equals(rel)) { activeTab = i; open(); return; }
        TABS.add(ScriptTab.open(rel));
        activeTab = TABS.size() - 1;
        selected = rel;
        open();
    }

    @Override
    protected boolean wantsTextInput() { return true; }

    @Override
    protected void onInit() {
        JsBridge.warmUp();
        ScriptManager.refresh();
        rebuildTree();
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected void renderBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, width, height, minecraft.level == null ? 0xFF0D1016 : 0x88000000);
    }

    private ScriptTab editor() { return activeTab >= 0 && activeTab < TABS.size() ? TABS.get(activeTab) : null; }

    // ------------------------------------------------------------------ tree

    private void rebuildTree() {
        nodes.clear();
        addChildren("", 0);
        if (edit != null && edit.kind != NameEdit.Kind.RENAME) {
            // the new entry's row: first in its folder, like VS Code
            int at = 0, depth = 0;
            if (!edit.folder.isEmpty()) {
                for (int i = 0; i < nodes.size(); i++) {
                    if (nodes.get(i).path.equals(edit.folder)) { at = i + 1; depth = nodes.get(i).depth + 1; break; }
                }
            }
            nodes.add(at, new Node(NEW_ROW, "", edit.kind == NameEdit.Kind.NEW_FOLDER, depth));
        }
    }

    private void addChildren(String dir, int depth) {
        List<ScriptFiles.Entry> kids;
        try {
            kids = ScriptManager.disk().scan(dir, 1, false);
        } catch (IOException | java.io.UncheckedIOException e) {
            say("Could not read scripts: " + e.getMessage());
            return;
        }
        kids.removeIf(e -> !e.directory() && !ScriptKinds.script(e.name()));
        kids.sort(Comparator.comparing((ScriptFiles.Entry e) -> !(depth == 0 && ScriptManager.isSystemFolder(e.name())))
            .thenComparing(e -> !e.directory()).thenComparing(ScriptFiles.Entry::name, String.CASE_INSENSITIVE_ORDER));
        for (var entry : kids) {
            nodes.add(new Node(entry.rel(), entry.name(), entry.directory(), depth));
            if (entry.directory() && EXPANDED.contains(entry.rel()) && depth < 8) addChildren(entry.rel(), depth + 1);
        }
    }

    private int treeTop() { return 46; }

    private int treeBottom() { return height - 64; }

    private int nodeY(int i) { return treeTop() + i * ROW - treeScroll; }

    private Node nodeAt(double mx, double my) {
        if (mx < 4 || mx >= SIDE_W - 4 || my < treeTop() || my >= treeBottom()) return null;
        int i = (int) ((my - treeTop() + treeScroll) / ROW);
        return i >= 0 && i < nodes.size() ? nodes.get(i) : null;
    }

    /** Folder a new file or folder goes into: the selected folder, or the selected file's folder. */
    private String targetFolder() {
        if (selected.isEmpty()) return "";
        for (Node node : nodes) if (node.path.equals(selected) && node.folder) return selected;
        int i = selected.lastIndexOf('/');
        return i < 0 ? "" : selected.substring(0, i);
    }

    private static String join(String folder, String name) { return folder.isEmpty() ? name : folder + "/" + name; }

    private static String parentOf(String rel) { int i = rel.lastIndexOf('/'); return i < 0 ? "" : rel.substring(0, i); }

    private static String nameOf(String rel) { return rel.substring(rel.lastIndexOf('/') + 1); }

    // ------------------------------------------------------------------ toolbar layout

    private static final String[] TOOLS = {"+ File", "+ Folder", "Rename", "Delete"};

    private int toolX(int i) { return 6 + i * ((SIDE_W - 12) / 4); }

    private int toolW() { return (SIDE_W - 12) / 4 - 2; }

    private int bottomY() { return height - 58; }

    private int tabsY() { return 4; }

    private int barY() { return tabsY() + TAB_H + 2; }

    private int editorX() { return SIDE_W + 6; }

    private int editorY() { return barY() + BAR_H + 4; }

    private record Tab(int index, int x, int w) {}

    private List<Tab> tabLayout() {
        var range = ScreenLayout.tabs(width - editorX() - 4, TABS.size(), activeTab);
        List<Tab> out = new ArrayList<>(range.count());
        for (int i = 0; i < range.count(); i++) {
            out.add(new Tab(range.first() + i, editorX() + i * (range.width() + 2), range.width()));
        }
        return out;
    }

    private void cycleTab(int delta) {
        activeTab = ScreenLayout.cycle(activeTab, delta, TABS.size());
        if (activeTab >= 0) selected = TABS.get(activeTab).fileName;
    }

    private record Bar(int run, int clear, int save, int path) {}

    private Bar bar() {
        int x = editorX();
        return new Bar(x, x + 64, x + 128, x + 180);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void render(GuiGraphicsExtractor g, int mx, int my, float delta) {
        treeScroll = ScreenLayout.scroll(treeScroll, 0, nodes.size() * ROW, treeBottom() - treeTop());
        drawSidebar(g, mx, my);
        drawEditorArea(g, mx, my);
        for (ScriptGui.Window w : new ArrayList<>(ScriptGui.WINDOWS.values())) {
            if (w.visible) drawWindow(g, w, mx, my);
        }
        if (dragNode != null && dragMoved) {
            Ui.text(g, font, (dragNode.folder ? "▸ " : "") + dragNode.name, mx + 8, my + 4, Ui.ACCENT);
        }
        if (!menu.isEmpty()) drawMenu(g, mx, my);
        String tip = tooltipAt(mx, my);
        if (tip != null) tooltip(g, tip, mx, my);
    }

    private void drawMenu(GuiGraphicsExtractor g, int mx, int my) {
        int h = menu.size() * MENU_ROW + 4;
        g.fill(menuX, menuY, menuX + MENU_W, menuY + h, 0xF0161A24);
        g.outline(menuX, menuY, MENU_W, h, Ui.BORDER);
        for (int i = 0; i < menu.size(); i++) {
            MenuItem it = menu.get(i);
            int y = menuY + 2 + i * MENU_ROW;
            if (Ui.inside(mx, my, menuX, y, MENU_W, MENU_ROW)) g.fill(menuX + 1, y, menuX + MENU_W - 1, y + MENU_ROW, 0xFF24304A);
            Ui.text(g, font, it.label(), menuX + 6, y + 3, it.danger() ? Ui.DANGER : Ui.TEXT);
        }
    }

    /** Right click in the tree: actions for that entry (or for the scripts folder when n is null). */
    private void openMenu(Node n, int x, int y) {
        menu.clear();
        selected = n == null ? "" : n.path;
        if (n == null || n.folder) {
            menu.add(new MenuItem("New script here", () -> startPrompt(NameEdit.Kind.NEW_FILE), false));
            menu.add(new MenuItem("New folder here", () -> startPrompt(NameEdit.Kind.NEW_FOLDER), false));
        }
        if (n != null && !n.folder) {
            menu.add(new MenuItem("Open", () -> openFile(n.path), false));
            menu.add(new MenuItem("Execute", () -> {
                for (int i = 0; i < TABS.size(); i++) {
                    var tab = TABS.get(i);
                    if (tab.fileName.equals(n.path) && tab.modified()) {
                        activeTab = i;
                        selected = n.path;
                        tab.run();
                        return;
                    }
                }
                try { ScriptManager.execute(n.path); } catch (Exception ex) { say(ex.getMessage()); }
            }, false));
        }
        if (n != null && !n.system()) {
            menu.add(new MenuItem("Rename / move", () -> startPrompt(NameEdit.Kind.RENAME), false));
            menu.add(new MenuItem("Duplicate", () -> {
                try {
                    String to = ScriptManager.duplicate(n.path);
                    expandTo(to);
                    selected = to;
                    rebuildTree();
                    say("Made " + nameOf(to));
                } catch (Exception ex) { say("Could not duplicate: " + ex.getMessage()); }
            }, false));
        }
        if (n != null) menu.add(new MenuItem("Copy path", () -> {
            minecraft.keyboardHandler.setClipboard(n.path);
            say("Copied " + n.path);
        }, false));
        menu.add(new MenuItem("Show in Explorer", ScriptsScreen::openFolder, false));
        if (n != null && !n.system()) menu.add(new MenuItem("Delete", () -> {
            confirmDeleteUntil = System.currentTimeMillis() + 3000;
            deleteSelected();
        }, true));
        menuX = Math.min(x, width - MENU_W - 2);
        menuY = Math.min(y, height - menu.size() * MENU_ROW - 6);
    }

    private void drawSidebar(GuiGraphicsExtractor g, int mx, int my) {
        Ui.panel(g, 0, 0, SIDE_W, height, Ui.BG);
        Ui.text(g, font, "Luancher", 8, 8, Ui.TEXT);
        String count = ScriptManager.runningCount() + " running";
        Ui.text(g, font, count, SIDE_W - 8 - Ui.width(font, count), 8, Ui.ACCENT);
        for (int i = 0; i < TOOLS.length; i++) {
            String label = i == 3 && System.currentTimeMillis() < confirmDeleteUntil ? "Sure?" : TOOLS[i];
            Ui.button(g, font, toolX(i), 22, toolW(), 14, label, Ui.inside(mx, my, toolX(i), 22, toolW(), 14), i == 3 && System.currentTimeMillis() < confirmDeleteUntil ? Ui.DANGER : 0);
        }
        g.fill(1, 40, SIDE_W - 1, 41, Ui.BORDER);


        Node hover = nodeAt(mx, my);
        g.enableScissor(1, treeTop(), SIDE_W - 1, treeBottom());
        try {
            if (nodes.isEmpty()) Ui.text(g, font, "No scripts yet. Click + File", 8, treeTop() + 2, Ui.MUTED);
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                int y = nodeY(i);
                if (y + ROW < treeTop() || y > treeBottom()) continue;
                boolean isSel = n.path.equals(selected);
                boolean dropTarget = dragNode != null && dragMoved && n == hover && n.folder && n != dragNode;
                if (isSel) g.fill(2, y, SIDE_W - 2, y + ROW, 0xFF24304A);
                else if (n == hover) g.fill(2, y, SIDE_W - 2, y + ROW, 0x30FFFFFF);
                if (dropTarget) g.outline(2, y, SIDE_W - 4, ROW, Ui.ACCENT);
                int x = 6 + n.depth * 9;
                if (edit != null && i == editRow()) {
                    if (n.folder) Ui.text(g, font, "▸", x, y + 2, Ui.MUTED);
                    FileIcons.draw(g, edit.tag(), x + 9, y + 2);
                    edit.render(g, font, x + 19, y, SIDE_W - x - 22, ROW);
                    continue;
                }
                if (n.folder) {
                    Ui.text(g, font, EXPANDED.contains(n.path) ? "▾" : "▸", x, y + 2, Ui.MUTED);
                    FileIcons.draw(g, EXPANDED.contains(n.path) ? "folder-open" : "folder", x + 9, y + 2);
                    if (n.system()) {
                        Ui.text(g, font, Ui.fit(font, n.name, SIDE_W - x - 36), x + 19, y + 2, Ui.ACCENT);
                        int lx = SIDE_W - 13, ly = y + 2;   // a small lock: shackle and body
                        g.outline(lx + 1, ly, 4, 4, Ui.MUTED);
                        g.fill(lx, ly + 3, lx + 6, ly + 8, Ui.MUTED);
                    } else {
                        Ui.text(g, font, Ui.fit(font, n.name, SIDE_W - x - 26), x + 19, y + 2, 0xFFE6C07B);
                    }
                } else {
                    LuaScript s = script(n.path);
                    int dot = s == null ? 0xFF555D70 : switch (s.status()) {
                        case RUNNING -> Ui.ACCENT;
                        case ERROR -> Ui.DANGER;
                        default -> 0xFF555D70;
                    };
                    g.fill(x + 1, y + 4, x + 5, y + 8, dot);
                    FileIcons.draw(g, ScriptKinds.tag(n.name), x + 9, y + 2);
                    String label = n.name;
                    long runs = ScriptManager.runningCount(n.path);
                    int right = runs > 0 ? 14 : 0;
                    Ui.text(g, font, Ui.fit(font, label, SIDE_W - x - 24 - right), x + 19, y + 2, isSel ? Ui.TEXT : 0xFFC8CDD8);
                    if (runs > 0) Ui.text(g, font, String.valueOf(runs), SIDE_W - 12, y + 2, Ui.ACCENT);
                }
            }
        } finally { g.disableScissor(); }
        if (edit != null && editRow() >= 0) {
            String msg = !editError.isEmpty() ? editError : edit.problem();
            if (msg != null) {
                int ey = nodeY(editRow()) + ROW;
                boolean err = !editError.isEmpty() || edit.isError();
                int w = Math.min(SIDE_W - 8, Ui.width(font, msg) + 8);
                g.fill(4, ey, 4 + w, ey + 12, err ? 0xF05A1620 : 0xF04A3A10);
                g.outline(4, ey, w, 12, err ? Ui.DANGER : Ui.WARN);
                Ui.text(g, font, Ui.fit(font, msg, w - 6), 7, ey + 2, Ui.TEXT);
            }
        }
        if (dragNode != null && dragMoved && my >= treeTop() && my < treeBottom() && hover == null) {
            g.outline(2, treeTop(), SIDE_W - 4, treeBottom() - treeTop(), Ui.ACCENT);
        }

        int by = bottomY();
        int half = (SIDE_W - 16) / 2;
        Ui.button(g, font, 6, by, half, 14, "Console (F9)", Ui.inside(mx, my, 6, by, half, 14), 0);
        Ui.button(g, font, 10 + half, by, half, 14, "Folder", Ui.inside(mx, my, 10 + half, by, half, 14), 0);
        Ui.button(g, font, 6, by + 18, half, 14, "Settings", Ui.inside(mx, my, 6, by + 18, half, 14), 0);
        Ui.button(g, font, 10 + half, by + 18, half, 14, "Refresh", Ui.inside(mx, my, 10 + half, by + 18, half, 14), 0);
        Ui.button(g, font, 6, by + 36, SIDE_W - 12, 14, "Stop all (End)", Ui.inside(mx, my, 6, by + 36, SIDE_W - 12, 14), Ui.DANGER);
    }

    private void drawEditorArea(GuiGraphicsExtractor g, int mx, int my) {
        ScriptTab ed = editor();
        for (Tab t : tabLayout()) {
            ScriptTab e = TABS.get(t.index);
            boolean active = t.index == activeTab;
            g.fill(t.x, tabsY(), t.x + t.w, tabsY() + TAB_H, active ? 0xFF1E2535 : 0xFF141821);
            if (active) g.fill(t.x, tabsY() + TAB_H - 2, t.x + t.w, tabsY() + TAB_H, Ui.ACCENT);
            String label = nameOf(e.fileName) + (e.modified() ? " *" : "");
            Ui.text(g, font, Ui.fit(font, label, t.w - 18), t.x + 4, tabsY() + 3, active ? Ui.TEXT : Ui.MUTED);
            boolean hx = Ui.inside(mx, my, t.x + t.w - 11, tabsY() + 1, 10, 12);
            Ui.text(g, font, "×", t.x + t.w - 9, tabsY() + 3, hx ? Ui.DANGER : Ui.MUTED);
        }
        if (ed == null) {
            int cx = editorX() + 10, cy = height / 3;
            int room = width - cx - 4;
            Ui.text(g, font, Ui.fit(font, "Ctrl+N  Create a script", room), cx, cy, Ui.TEXT);
            Ui.text(g, font, Ui.fit(font, "Enter a name and press Enter. Lua is the default.", room), cx, cy + 14, Ui.MUTED);
            Ui.text(g, font, Ui.fit(font, "F5  Save and execute", room), cx, cy + 28, Ui.MUTED);
            Ui.text(g, font, Ui.fit(font, "F8  Go to the error    F9  Console", room), cx, cy + 42, Ui.MUTED);
            if (minecraft.level == null) Ui.text(g, font, Ui.fit(font, "Player functions need a world. Other scripts can run here.", width - cx - 4), cx, cy + 62, Ui.WARN);
            return;
        }
        Bar b = bar();
        int y = barY();
        Ui.button(g, font, b.run, y, 60, BAR_H - 2, "Execute", Ui.inside(mx, my, b.run, y, 60, BAR_H - 2), Ui.ACCENT);
        Ui.button(g, font, b.clear, y, 60, BAR_H - 2, "Clear", Ui.inside(mx, my, b.clear, y, 60, BAR_H - 2), Ui.DANGER);
        Ui.button(g, font, b.save, y, 48, BAR_H - 2, "Save", Ui.inside(mx, my, b.save, y, 48, BAR_H - 2), 0);
        String path = ed.fileName;
        int px = b.path + 4;
        int pathW = langX(0) - px - 6;
        if (translating != null) Ui.text(g, font, Ui.fit(font, "Translating to " + LANG_NAMES[translatingTo] + "...", pathW), px, y + 4, Ui.ACCENT);
        else if (System.currentTimeMillis() < flashUntil) Ui.text(g, font, Ui.fit(font, flash, pathW), px, y + 4, Ui.WARN);
        else Ui.text(g, font, Ui.fit(font, path, pathW), px, y + 4, Ui.MUTED);
        int cur = langOf(ed.fileName);
        for (int i = 0; i < LANGS.length; i++) {
            boolean off = !langAvailable(i);
            boolean hover = Ui.inside(mx, my, langX(i), y, 40, BAR_H - 2);
            Ui.button(g, font, langX(i), y, 40, BAR_H - 2, LANG_LABELS[i], hover && !off, i == cur ? Ui.ACCENT : 0);
            if (off) g.fill(langX(i), y, langX(i) + 40, y + BAR_H - 2, 0x88000000);
        }
        pollTranslation();
        ed.setBounds(editorX(), editorY(), width - editorX() - 4, height - editorY() - 4);
        ed.render(g, mx, my);
    }

    private String tooltipAt(int mx, int my) {
        if (dragNode != null || !menu.isEmpty()) return null;
        Node hn = edit == null ? nodeAt(mx, my) : null;
        if (hn != null && hn.system()) {
            return switch (hn.path) {
                case "autorun" -> "autorun: scripts here run by themselves when Minecraft starts";
                case "workspace" -> "workspace: files your scripts save (configs). Services.FileService reads and writes here";
                default -> "libraries: modules for require(\"name\"). Launcher libraries are installed here";
            };
        }
        for (int i = 0; i < TOOLS.length; i++) {
            if (Ui.inside(mx, my, toolX(i), 22, toolW(), 14)) {
                return switch (i) {
                    case 0 -> "New script in the selected folder (Ctrl+N, or double-click an empty spot)";
                    case 1 -> "New folder in the selected folder (Ctrl+Shift+N)";
                    case 2 -> "Rename the selected file or folder";
                    default -> "Delete the selected file or empty folder";
                };
            }
        }
        if (editor() != null && Ui.inside(mx, my, bar().run, barY(), 60, BAR_H - 2)) return "F5 save and execute   Shift+F5 profile   F7 report in console";
        if (editor() != null && Ui.inside(mx, my, bar().clear, barY(), 60, BAR_H - 2)) return "Stop this script and undo its game changes. End stops every script";
        if (editor() != null) {
            for (int i = 0; i < LANGS.length; i++) {
                if (Ui.inside(mx, my, langX(i), barY(), 40, BAR_H - 2)) {
                    return langOf(editor().fileName) == i ? "This script is in " + LANG_NAMES[i]
                        : langAvailable(i) ? "Translate this script to " + LANG_NAMES[i]
                        : LANG_NAMES[i] + " needs the " + (i == 0 ? "ScratchCode" : "PyCode") + " addon (launcher, Addons tab)";
                }
            }
        }
        return null;
    }

    private static LuaScript script(String rel) {
        LuaScript last = null;
        for (LuaScript s : ScriptManager.executions()) if (s.name.equals(rel)) last = s;
        return last;
    }

    private static boolean langAvailable(int i) {
        return i == 1 || (i == 0 && Addons.enabled("scratchcode")) || (i == 2 && Addons.enabled("pycode"));
    }

    private static String langBase(String rel) {
        return ScriptKinds.base(rel);
    }

    /** Starts translating the open script to another language (on the JavaScript thread). */
    private void switchLanguage(ScriptTab ed, int to) {
        int from = langOf(ed.fileName);
        if (to == from || translating != null) return;
        if (!langAvailable(to)) {
            say((to == 0 ? "ScratchCode" : "PyCode") + " is off: turn it on in the launcher, Addons tab");
            return;
        }
        // .mlua / .mpy / .mblock stay in the "m" family, the plain ones in theirs
        boolean m = ScriptKinds.extension(ed.fileName).toLowerCase(java.util.Locale.ROOT).startsWith(".m");
        String target = langBase(ed.fileName) + (m ? M_EXT[to] : LANG_EXT[to]);
        try {
            replacing = Files.exists(ScriptManager.resolveSafe(target), java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (IllegalArgumentException ex) { say(ex.getMessage()); return; }
        if (replacing && !(target.equals(confirmReplace) && System.currentTimeMillis() < confirmReplaceUntil)) {
            confirmReplace = target;
            confirmReplaceUntil = System.currentTimeMillis() + 4000;
            say(nameOf(target) + " already exists. Click " + LANG_LABELS[to] + " again to replace it");
            return;
        }
        confirmReplace = "";
        if (ed.modified() && !ed.save()) return;
        translatingFrom = ed.fileName;
        translatingTarget = target;
        translatingTab = ed;
        translatingTo = to;
        translating = JsBridge.call("translate", ed.code(), LANGS[from], LANGS[to], nameOf(target));
    }

    /** When the translation is done: writes the new file, moves the old one to scripts/.old and opens the new one. */
    private void pollTranslation() {
        if (translating == null || !translating.isDone()) return;
        var f = translating;
        ScriptTab old = translatingTab;
        int to = translatingTo;
        translating = null;
        translatingTab = null;
        String json;
        try {
            json = f.join();
        } catch (Exception ex) {
            say("Could not translate to " + LANG_NAMES[to] + ": " + JsBridge.error(ex) + ". Nothing was changed");
            return;
        }
        try {
            var o = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            String text = o.get("text").getAsString();
            int raw = o.has("raw") ? o.get("raw").getAsInt() : 0;
            String oldRel = old.fileName;
            if (!oldRel.equals(translatingFrom) || old.modified()) {
                say("The source changed. Translate again.");
                return;
            }
            String newRel = translatingTarget;
            var files = ScriptManager.disk();
            files.child(oldRel);
            String backup = ScriptManager.uniqueName(".old/" + nameOf(oldRel));
            files.write(newRel, text.replace("\n", System.lineSeparator()), !replacing);
            files.move(oldRel, backup);
            int idx = TABS.indexOf(old);
            ScriptTab fresh = ScriptTab.open(newRel);
            if (idx >= 0) TABS.set(idx, fresh); else { TABS.add(fresh); activeTab = TABS.size() - 1; }
            selected = newRel;
            ScriptManager.refresh();
            rebuildTree();
            say("Translated to " + LANG_NAMES[to] + ": " + nameOf(newRel)
                + (raw > 0 ? " (" + raw + " part" + (raw == 1 ? "" : "s") + " stay as Lua code blocks)" : "")
                + ". The old file is in scripts/.old");
        } catch (Exception ex) {
            say("Could not save the translation: " + ex.getMessage());
        }
    }

    private void say(String msg) {
        flash = msg;
        flashUntil = System.currentTimeMillis() + 3500;
    }

    // ------------------------------------------------------------------ actions

    private void startPrompt(NameEdit.Kind k) {
        menu.clear();
        editError = "";
        if (k == NameEdit.Kind.RENAME && (selected.isEmpty() || ScriptManager.isSystemFolder(selected))) {
            say(selected.isEmpty() ? "Select a file or folder first" : selected + " is a system folder");
            return;
        }
        String folder = targetFolder();
        try { edit = new NameEdit(k, folder, selected); }
        catch (IllegalArgumentException e) { say(e.getMessage()); return; }
        if (!folder.isEmpty()) { expandTo(folder); EXPANDED.add(folder); }
        rebuildTree();
        int row = editRow();
        if (row >= 0) {   // scroll the row into view
            int y = row * ROW;
            if (y < treeScroll) treeScroll = y;
            else if (y + ROW > treeScroll + treeBottom() - treeTop()) treeScroll = y + ROW - (treeBottom() - treeTop());
        }
    }

    /** The tree row of the name box, or -1. */
    private int editRow() {
        if (edit == null) return -1;
        String key = edit.kind == NameEdit.Kind.RENAME ? edit.renaming : NEW_ROW;
        for (int i = 0; i < nodes.size(); i++) if (nodes.get(i).path.equals(key)) return i;
        return -1;
    }

    private void cancelEdit() {
        edit = null;
        editError = "";
        rebuildTree();
    }

    /** Opens every folder on the way to rel, so a new entry is visible. */
    private static void expandTo(String rel) {
        String p = parentOf(rel);
        while (!p.isEmpty()) { EXPANDED.add(p); p = parentOf(p); }
    }

    private void confirmPrompt() {
        NameEdit d = edit;
        if (d.text.trim().isEmpty() && d.kind != NameEdit.Kind.RENAME) { cancelEdit(); return; }
        String rel;
        try {
            rel = d.target();
        } catch (IllegalArgumentException e) {
            editError = e.getMessage();
            return;
        }
        try {
            switch (d.kind) {
                case NEW_FILE -> {
                    ScriptManager.disk().write(rel, NameEdit.content(rel), true);
                    expandTo(rel);
                    ScriptManager.refresh();
                    edit = null;
                    rebuildTree();
                    openFile(rel);
                    return;
                }
                case NEW_FOLDER -> {
                    ScriptManager.createFolder(rel);
                    expandTo(rel);
                    EXPANDED.add(rel);
                    selected = rel;
                }
                case RENAME -> {
                    if (!rel.equals(d.renaming)) {
                        moveEntry(d.renaming, rel);
                        expandTo(rel);
                    }
                }
            }
            edit = null;
            editError = "";
            rebuildTree();
        } catch (Exception e) {
            editError = e.getMessage() == null ? e.toString() : e.getMessage();
        }
    }

    /** Moves a file or folder and keeps open tabs pointing at the new place. */
    private void moveEntry(String from, String to) throws IOException {
        for (ScriptTab e : TABS) if ((e.fileName.equals(from) || e.fileName.startsWith(from + "/")) && e.modified()) e.save();
        ScriptManager.move(from, to);
        for (ScriptTab e : TABS) {
            if (e.fileName.equals(from)) e.fileName = to;
            else if (e.fileName.startsWith(from + "/")) e.fileName = to + e.fileName.substring(from.length());
        }
        if (EXPANDED.remove(from)) EXPANDED.add(to);
        selected = to;
        say("Moved to " + (parentOf(to).isEmpty() ? "scripts" : parentOf(to)));
    }

    private void deleteSelected() {
        if (selected.isEmpty()) return;
        if (System.currentTimeMillis() > confirmDeleteUntil) { confirmDeleteUntil = System.currentTimeMillis() + 3000; return; }
        confirmDeleteUntil = 0;
        try {
            ScriptManager.delete(selected);
            for (int i = TABS.size() - 1; i >= 0; i--) if (TABS.get(i).fileName.equals(selected)) closeTab(i, true);
            selected = "";
            rebuildTree();
        } catch (java.nio.file.DirectoryNotEmptyException e) {
            say("The folder is not empty");
        } catch (Exception e) {
            say("Could not delete: " + e.getMessage());
        }
    }

    private void closeTab(int i, boolean force) {
        ScriptTab e = TABS.get(i);
        if (e.modified() && !force) e.save();
        TABS.remove(i);
        if (activeTab >= TABS.size()) activeTab = TABS.size() - 1;
        else if (i < activeTab) activeTab--;
    }

    // ------------------------------------------------------------------ input

    @Override
    protected boolean onMouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mx = e.x(), my = e.y();
        boolean left = Ui.isLeft(e);
        if (edit != null) {
            int row = editRow();
            if (row >= 0 && mx < SIDE_W && my >= nodeY(row) && my < nodeY(row) + ROW && edit.inside(mx)) {
                edit.click(mx);
                return true;
            }
            // a click elsewhere: keep a good name (like VS Code), drop an empty or bad one
            if (edit.isError() || edit.text.trim().isEmpty()) cancelEdit(); else confirmPrompt();
            if (edit != null) return true;
        }
        if (left && doubleClick && mx < SIDE_W && my >= treeTop() && my < treeBottom() && nodeAt(mx, my) == null) {
            selected = "";
            startPrompt(NameEdit.Kind.NEW_FILE);
            return true;
        }
        ScriptGui.Window w = windowAt(mx, my);
        if (w != null && left) {
            focusedText = null;
            ScriptGui.bringToFront(w);
            if (my < w.y + TITLE_H) { dragging = w; dragDX = (int) mx - w.x; dragDY = (int) my - w.y; return true; }
            clickWidget(w, mx, my);
            return true;
        }
        focusedText = null;
        if (!menu.isEmpty()) {
            int i = (int) ((my - menuY - 2) / MENU_ROW);
            boolean in = mx >= menuX && mx < menuX + MENU_W && my >= menuY + 2 && i >= 0 && i < menu.size();
            MenuItem it = in && left ? menu.get(i) : null;
            menu.clear();
            if (it != null) it.action().run();
            return true;
        }
        if (!left) {
            if (mx < SIDE_W && edit == null && my >= treeTop() && my < treeBottom()) openMenu(nodeAt(mx, my), (int) mx, (int) my);
            return true;
        }
        if (mx < SIDE_W) { clickSidebar(mx, my); return true; }
        // Tabs
        for (Tab t : tabLayout()) {
            int i = t.index;
            if (Ui.inside(mx, my, t.x, tabsY(), t.w, TAB_H)) {
                if (mx >= t.x + t.w - 11) closeTab(i, false); else { activeTab = i; selected = TABS.get(i).fileName; }
                return true;
            }
        }
        ScriptTab ed = editor();
        if (ed == null) return true;
        Bar b = bar();
        int y = barY();
        if (Ui.inside(mx, my, b.run, y, 60, BAR_H - 2)) { ed.run(); return true; }
        if (Ui.inside(mx, my, b.clear, y, 60, BAR_H - 2)) { clearShown(ed.fileName); return true; }
        if (Ui.inside(mx, my, b.save, y, 48, BAR_H - 2)) { ed.save(); return true; }
        for (int i = 0; i < LANGS.length; i++) {
            if (Ui.inside(mx, my, langX(i), y, 40, BAR_H - 2)) { switchLanguage(ed, i); return true; }
        }
        return ed.mouseClicked(e);
    }

    private void clearShown(String name) {
        int n = ScriptManager.clear(name);
        say(n == 0 ? nameOf(name) + " is not running" : "Stopped " + nameOf(name));
    }

    /** A file name or a text box in the panel has the keyboard. */
    boolean typingName() { return edit != null || focusedText != null; }

    private void clickSidebar(double mx, double my) {
        for (int i = 0; i < TOOLS.length; i++) {
            if (!Ui.inside(mx, my, toolX(i), 22, toolW(), 14)) continue;
            switch (i) {
                case 0 -> startPrompt(NameEdit.Kind.NEW_FILE);
                case 1 -> startPrompt(NameEdit.Kind.NEW_FOLDER);
                case 2 -> { if (!selected.isEmpty()) startPrompt(NameEdit.Kind.RENAME); else say("Select a file or folder first"); }
                default -> { if (!selected.isEmpty()) deleteSelected(); else say("Select a file or folder first"); }
            }
            return;
        }
        int by = bottomY();
        int half = (SIDE_W - 16) / 2;
        if (Ui.inside(mx, my, 6, by, half, 14)) { minecraft.gui.setScreen(new ConsoleScreen(this)); return; }
        if (Ui.inside(mx, my, 10 + half, by, half, 14)) { openFolder(); return; }
        if (Ui.inside(mx, my, 6, by + 18, half, 14)) { minecraft.gui.setScreen(new SettingsScreen(this)); return; }
        if (Ui.inside(mx, my, 10 + half, by + 18, half, 14)) { ScriptManager.refresh(); rebuildTree(); return; }
        if (Ui.inside(mx, my, 6, by + 36, SIDE_W - 12, 14)) { ScriptManager.clear(); return; }
        Node n = nodeAt(mx, my);
        if (n != null) {
            dragNode = n;
            dragStartX = mx;
            dragStartY = my;
            dragMoved = false;
        } else if (my >= treeTop() && my < treeBottom()) {
            selected = "";
        }
    }

    @Override
    protected boolean onMouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging != null) {
            dragging.x = ScreenLayout.clampWindow((int) e.x() - dragDX, dragging.width, width);
            dragging.y = ScreenLayout.clampWindow((int) e.y() - dragDY, windowHeight(dragging), height);
            return true;
        }
        if (activeSlider != null) {
            ScriptGui.Window w = activeSlider.window;
            updateSlider(activeSlider, w.x + PAD, w.width - PAD * 2, e.x());
            return true;
        }
        if (dragNode != null) {
            if (Math.abs(e.x() - dragStartX) + Math.abs(e.y() - dragStartY) > 4) dragMoved = true;
            return true;
        }
        ScriptTab ed = editor();
        return ed != null && ed.mouseDragged(e);
    }

    @Override
    protected boolean onMouseReleased(MouseButtonEvent e) {
        dragging = null;
        activeSlider = null;
        if (dragNode != null) {
            Node n = dragNode;
            dragNode = null;
            if (!dragMoved) {
                // A click: folders open/close, files open in a tab.
                selected = n.path;
                if (n.folder) { if (!EXPANDED.remove(n.path)) EXPANDED.add(n.path); rebuildTree(); }
                else openFile(n.path);
                return true;
            }
            Node target = nodeAt(e.x(), e.y());
            String folder;
            if (target == null) {
                if (e.x() >= SIDE_W || e.y() < treeTop() || e.y() >= treeBottom()) return true;
                folder = "";
            } else {
                folder = target.folder ? target.path : parentOf(target.path);
            }
            if (folder.equals(parentOf(n.path))) return true;
            try {
                moveEntry(n.path, ScriptManager.uniqueName(join(folder, n.name)));
                if (!folder.isEmpty()) EXPANDED.add(folder);
            } catch (Exception ex) {
                say("Could not move: " + ex.getMessage());
            }
            rebuildTree();
            return true;
        }
        ScriptTab ed = editor();
        return ed != null && ed.mouseReleased(e);
    }

    @Override
    protected boolean onMouseScrolled(double mx, double my, double sx, double sy) {
        if (mx >= editorX() && my >= tabsY() && my < tabsY() + TAB_H && sy != 0) {
            cycleTab(sy > 0 ? -1 : 1);
            return true;
        }
        if (mx < SIDE_W) {
            int max = Math.max(0, nodes.size() * ROW - (treeBottom() - treeTop()));
            treeScroll = (int) Math.max(0, Math.min(max, treeScroll - sy * 12));
            return true;
        }
        ScriptTab ed = editor();
        return ed != null && ed.mouseScrolled(mx, my, sy);
    }

    @Override
    protected boolean onKeyPressed(KeyEvent e) {
        int key = e.key();
        if (!menu.isEmpty()) { if (key == InputConstants.KEY_ESCAPE) menu.clear(); return true; }
        if (edit != null) {
            editError = "";
            switch (edit.keyPressed(e)) {
                case OK -> confirmPrompt();
                case CANCEL -> cancelEdit();
                default -> { }
            }
            return true;
        }
        if (focusedText != null) {
            if (key == InputConstants.KEY_ESCAPE) { focusedText = null; return true; }
            if (key == InputConstants.KEY_BACKSPACE) {
                if (!focusedText.input.isEmpty()) focusedText.input = focusedText.input.substring(0, focusedText.input.offsetByCodePoints(focusedText.input.length(), -1));
                return true;
            }
            if (key == InputConstants.KEY_RETURN) {
                focusedText.window.owner.queue("gui", (double) focusedText.id, focusedText.input);
                focusedText = null;
            }
            return true;
        }
        boolean ctrl = e.hasControlDown();
        if (ctrl && key == InputConstants.KEY_W && activeTab >= 0) { closeTab(activeTab, false); return true; }
        if (ctrl && key == InputConstants.KEY_N) { startPrompt(e.hasShiftDown() ? NameEdit.Kind.NEW_FOLDER : NameEdit.Kind.NEW_FILE); return true; }
        if (ctrl && key == InputConstants.KEY_TAB && !TABS.isEmpty()) {
            cycleTab(e.hasShiftDown() ? -1 : 1);
            return true;
        }
        ScriptTab ed = editor();
        if (ed != null) {
            if (ed.keyPressed(e)) return true;
        } else {
            if (LuancherMod.openPanel != null && LuancherMod.openPanel.matches(e)) { onClose(); return true; }
        }
        if (key == InputConstants.KEY_ESCAPE) { onClose(); return true; }
        if (LuancherMod.openConsole != null && LuancherMod.openConsole.matches(e)) { minecraft.gui.setScreen(new ConsoleScreen(this)); return true; }
        return true;
    }

    @Override
    protected boolean onCharTyped(CharacterEvent e) {
        if (!e.isAllowedChatCharacter()) return false;
        if (edit != null) {
            edit.charTyped(e.codepointAsString());
            editError = "";
            return true;
        }
        if (focusedText != null) {
            focusedText.input += TextLayout.limit(e.codepointAsString(), 256 - focusedText.input.length());
            return true;
        }
        ScriptTab ed = editor();
        return ed != null && ed.charTyped(e);
    }

    private static void openFolder() {
        try {
            new ProcessBuilder("explorer.exe", ScriptManager.disk().resolve("").toString()).start();
        } catch (Exception ex) {
            LuaLog.warn("Luancher", "Could not open the folder: " + ScriptManager.scriptsDir());
        }
    }

    @Override
    public void onClose() {
        for (ScriptTab ed : TABS) if (ed.modified()) ed.save();
        minecraft.gui.setScreen(parent instanceof ConsoleScreen || parent instanceof SettingsScreen ? null : parent);
    }

    // ------------------------------------------------------------------ legacy gui.window windows

    private int windowHeight(ScriptGui.Window w) {
        int h = TITLE_H + PAD;
        for (ScriptGui.Widget wd : w.widgets) if (wd.visible) h += widgetHeight(wd) + 4;
        return h + PAD - 4;
    }

    private static int widgetHeight(ScriptGui.Widget w) {
        return switch (w.kind) {
            case LABEL -> 10;
            case SEPARATOR -> 3;
            case SLIDER -> 22;
            default -> 16;
        };
    }

    private void drawWindow(GuiGraphicsExtractor g, ScriptGui.Window w, int mx, int my) {
        int h = windowHeight(w);
        w.x = ScreenLayout.clampWindow(w.x, w.width, width);
        w.y = ScreenLayout.clampWindow(w.y, h, height);
        Ui.panel(g, w.x, w.y, w.width, h, Ui.PANEL);
        g.fill(w.x + 1, w.y + 1, w.x + w.width - 1, w.y + TITLE_H, Ui.PANEL_2);
        Ui.text(g, font, Ui.fit(font, w.title, w.width - 16), w.x + 5, w.y + 3, Ui.TEXT);
        int y = w.y + TITLE_H + PAD;
        int x = w.x + PAD;
        int cw = w.width - PAD * 2;
        for (ScriptGui.Widget wd : w.widgets) {
            if (!wd.visible) continue;
            boolean hover = Ui.inside(mx, my, x, y, cw, widgetHeight(wd));
            switch (wd.kind) {
                case LABEL -> Ui.text(g, font, Ui.fit(font, wd.text, cw), x, y + 1, Ui.TEXT);
                case SEPARATOR -> g.fill(x, y + 1, x + cw, y + 2, Ui.BORDER);
                case BUTTON -> Ui.button(g, font, x, y, cw, 16, wd.text, hover, 0);
                case TOGGLE -> {
                    if (hover) g.fill(x - 2, y, x + cw + 2, y + 16, 0x20FFFFFF);
                    Ui.text(g, font, Ui.fit(font, wd.text, cw - 26), x, y + 4, Ui.TEXT);
                    Ui.toggle(g, x + cw - 18, y + 3, wd.checked);
                }
                case SLIDER -> {
                    String val = wd.value == Math.rint(wd.value) ? String.valueOf((long) wd.value) : String.format(java.util.Locale.ROOT, "%.2f", wd.value);
                    Ui.text(g, font, Ui.fit(font, wd.text, cw - Ui.width(font, val) - 6), x, y, Ui.TEXT);
                    Ui.text(g, font, val, x + cw - Ui.width(font, val), y, Ui.ACCENT);
                    int ty = y + 14;
                    g.fill(x, ty, x + cw, ty + 4, 0xFF3A4256);
                    double t = wd.max > wd.min ? (wd.value - wd.min) / (wd.max - wd.min) : 0;
                    int fx = x + (int) Math.round(t * cw);
                    g.fill(x, ty, fx, ty + 4, Ui.ACCENT_DARK);
                    g.fill(fx - 2, ty - 3, fx + 2, ty + 7, hover || activeSlider == wd ? 0xFFFFFFFF : Ui.ACCENT);
                }
                case TEXTBOX -> {
                    boolean focused = focusedText == wd;
                    g.fill(x, y, x + cw, y + 16, 0xFF10131A);
                    g.outline(x, y, cw, 16, focused ? Ui.BLUE : Ui.BORDER);
                    String shown = wd.input.isEmpty() && !focused ? wd.text : wd.input;
                    Ui.text(g, font, Ui.fit(font, shown, cw - 8), x + 4, y + 4, wd.input.isEmpty() && !focused ? Ui.MUTED : Ui.TEXT);
                }
            }
            y += widgetHeight(wd) + 4;
        }
    }

    private ScriptGui.Window windowAt(double mx, double my) {
        List<ScriptGui.Window> list = new ArrayList<>(ScriptGui.WINDOWS.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            ScriptGui.Window w = list.get(i);
            if (w.visible && Ui.inside(mx, my, w.x, w.y, w.width, windowHeight(w))) return w;
        }
        return null;
    }

    private void clickWidget(ScriptGui.Window w, double mx, double my) {
        int y = w.y + TITLE_H + PAD;
        int x = w.x + PAD;
        int cw = w.width - PAD * 2;
        for (ScriptGui.Widget wd : w.widgets) {
            if (!wd.visible) continue;
            int h = widgetHeight(wd);
            if (Ui.inside(mx, my, x, y, cw, h)) {
                switch (wd.kind) {
                    case BUTTON -> wd.window.owner.queue("gui", (double) wd.id, true);
                    case TOGGLE -> { wd.checked = !wd.checked; wd.window.owner.queue("gui", (double) wd.id, wd.checked); }
                    case SLIDER -> { activeSlider = wd; updateSlider(wd, x, cw, mx); }
                    case TEXTBOX -> focusedText = wd;
                    default -> { }
                }
                return;
            }
            y += h + 4;
        }
    }

    private void updateSlider(ScriptGui.Widget wd, int x, int cw, double mx) {
        double t = Math.max(0, Math.min(1, (mx - x) / cw));
        double range = wd.max - wd.min;
        double v = wd.min + t * range;
        v = range >= 10 ? Math.round(v) : Math.round(v * 100) / 100.0;
        if (v != wd.value) {
            wd.value = v;
            wd.window.owner.queue("gui", (double) wd.id, v);
        }
    }
}
