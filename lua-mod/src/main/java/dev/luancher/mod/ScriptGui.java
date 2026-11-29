package dev.luancher.mod;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Windows and widgets created by scripts through the `gui` Lua library. Drawn by {@link ScriptsScreen}. */
public final class ScriptGui {
    private ScriptGui() {}

    public enum Kind { LABEL, BUTTON, TOGGLE, SLIDER, TEXTBOX, SEPARATOR }

    public static final class Widget {
        final int id;
        final Window window;
        final Kind kind;
        String text;
        double min, max, value;
        boolean checked;
        boolean visible = true;
        String input = "";

        Widget(int id, Window window, Kind kind) {
            this.id = id;
            this.window = window;
            this.kind = kind;
        }
    }

    public static final class Window {
        final int id;
        final LuaScript owner;
        String title;
        int x, y, width;
        boolean visible = true;
        final List<Widget> widgets = new ArrayList<>();

        Window(int id, LuaScript owner) {
            this.id = id;
            this.owner = owner;
        }
    }

    private static int nextId = 1;
    /** Insertion order is the draw order; the last window is on top. */
    static final Map<Integer, Window> WINDOWS = new LinkedHashMap<>();
    static final Map<Integer, Widget> WIDGETS = new LinkedHashMap<>();

    static int createWindow(LuaScript owner, String title, int x, int y, int width) {
        long count = WINDOWS.values().stream().filter(w -> w.owner == owner).count();
        if (count >= 16) throw new IllegalStateException("Too many windows in one script (limit 16)");
        Window w = new Window(nextId++, owner);
        w.title = title;
        int slot = WINDOWS.size() % 6;
        w.x = x >= 0 ? x : 196 + slot * 36;
        w.y = y >= 0 ? y : 12 + slot * 26;
        w.width = Math.max(100, Math.min(width, 400));
        WINDOWS.put(w.id, w);
        return w.id;
    }

    static int addWidget(LuaScript owner, int windowId, String kind, String text, double a, double b, double c, boolean flag) {
        Window w = window(owner, windowId);
        if (w.widgets.size() >= 64) throw new IllegalStateException("Too many elements in one window (limit 64)");
        Kind k = switch (kind) {
            case "label" -> Kind.LABEL;
            case "button" -> Kind.BUTTON;
            case "toggle" -> Kind.TOGGLE;
            case "slider" -> Kind.SLIDER;
            case "textbox" -> Kind.TEXTBOX;
            case "separator" -> Kind.SEPARATOR;
            default -> throw new IllegalArgumentException("Unknown GUI element: " + kind);
        };
        Widget widget = new Widget(nextId++, w, k);
        widget.text = text;
        widget.checked = flag;
        if (k == Kind.SLIDER) {
            widget.min = Math.min(a, b);
            widget.max = Math.max(a, b);
            widget.value = Math.max(widget.min, Math.min(widget.max, c));
        }
        w.widgets.add(widget);
        WIDGETS.put(widget.id, widget);
        return widget.id;
    }

    static Window window(LuaScript owner, int id) {
        Window w = WINDOWS.get(id);
        if (w == null || w.owner != owner) throw new IllegalArgumentException("The window does not exist");
        return w;
    }

    static Widget widget(LuaScript owner, int id) {
        Widget w = WIDGETS.get(id);
        if (w == null || w.window.owner != owner) throw new IllegalArgumentException("The GUI element does not exist");
        return w;
    }

    static Object value(Widget w) {
        return switch (w.kind) {
            case TOGGLE -> w.checked;
            case SLIDER -> w.value;
            case TEXTBOX -> w.input;
            default -> w.text;
        };
    }

    static void set(LuaScript owner, int id, String key, Object v) {
        Widget w = widget(owner, id);
        switch (key) {
            case "text" -> { if (w.kind == Kind.TEXTBOX) w.input = String.valueOf(v); else w.text = String.valueOf(v); }
            case "visible" -> w.visible = Boolean.TRUE.equals(v);
            case "value" -> {
                switch (w.kind) {
                    case TOGGLE -> w.checked = Boolean.TRUE.equals(v);
                    case SLIDER -> w.value = Math.max(w.min, Math.min(w.max, ((Number) v).doubleValue()));
                    case TEXTBOX -> w.input = String.valueOf(v);
                    default -> w.text = String.valueOf(v);
                }
            }
            default -> throw new IllegalArgumentException("Unknown property: " + key);
        }
    }

    static void setWindow(LuaScript owner, int id, String key, Object v) {
        Window w = window(owner, id);
        switch (key) {
            case "title" -> w.title = String.valueOf(v);
            case "visible" -> w.visible = Boolean.TRUE.equals(v);
            default -> throw new IllegalArgumentException("Unknown window property: " + key);
        }
    }

    static void destroy(LuaScript owner, int id) {
        Window w = window(owner, id);
        WINDOWS.remove(w.id);
        for (Widget widget : w.widgets) WIDGETS.remove(widget.id);
    }

    static boolean owns(LuaScript owner) {
        for (Window w : WINDOWS.values()) if (w.owner == owner) return true;
        return false;
    }

    static void removeOwnedBy(LuaScript owner) {
        Iterator<Window> it = WINDOWS.values().iterator();
        while (it.hasNext()) {
            Window w = it.next();
            if (w.owner == owner) {
                for (Widget widget : w.widgets) WIDGETS.remove(widget.id);
                it.remove();
            }
        }
    }

    static void bringToFront(Window w) {
        WINDOWS.remove(w.id);
        WINDOWS.put(w.id, w);
    }
}
