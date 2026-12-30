package dev.luancher.mod;

import java.util.List;

/** No window or font renderer. Exercise the same pixel bounds and navigation as the screens. */
final class LayoutChecks {
    static void run() {
        int cases = 0;
        for (int[] size : new int[][]{{160,90}, {320,240}, {854,480}, {1280,720}, {1920,1080}, {7680,4320}, {512,2048}}) {
            for (int setting = 0; setting <= 4; setting++) {
                int gui = setting == 0 ? Math.max(1, Math.min(size[0] / 320, size[1] / 240)) : setting;
                int w = Math.ceilDiv(size[0], gui), h = Math.ceilDiv(size[1], gui);
                for (float ui : new float[]{0.75f, 1, 2, 3, 4}) {
                    for (var panel : ScreenLayout.Panel.values()) {
                        var v = panel.fit(w, h, ui / gui);
                        check(v.width() * v.scale() <= w + 0.001 && v.height() * v.scale() <= h + 0.001, "viewport");
                        check(v.scale() > 0 && v.scale() <= ui / gui, "scale");
                        switch (panel) {
                            case EDITOR -> {
                                check(v.width() - 130 > 178 + 128 + 48 && v.height() - 58 > 46 + 12, "toolbar and tree");
                                for (int total : new int[]{1, 6, 9, 1000}) {
                                    for (int index : new int[]{0, total / 2, total - 1}) {
                                        int available = v.width() - 182;
                                        var tabs = ScreenLayout.tabs(available, total, index);
                                        check(tabs.first() <= index && tabs.first() + tabs.count() > index, "active tab");
                                        check(tabs.first() >= 0 && tabs.first() + tabs.count() <= total, "tab bounds");
                                        check(tabs.width() >= 60 && (tabs.width() + 2) * tabs.count() <= available + 2, "tab gaps");
                                    }
                                }
                            }
                            case SETTINGS -> check(v.width() >= 270 && v.height() >= 392, "settings panel and footer");
                            case CONSOLE -> check(v.width() >= 400 && (v.height() - 70) / 10 > 1, "log and command");
                        }
                        cases++;
                    }
                    for (int y : new int[]{-30, 0, h / 2, h - 20, h}) {
                        var d = ScreenLayout.dropdown(w, h, w - 80, y, 120, 20, 200);
                        check(d.x() >= 0 && d.x() + d.width() <= w && d.y() >= 0 && d.y() + d.height() <= h, "dropdown bounds");
                        check(d.count() > 0 && d.reveal(0, 199, 200) + d.count() == 200, "last option reachable");
                        check(d.reveal(99, 0, 200) == 0, "first option reachable");
                    }
                }
            }
        }
        check(ScreenLayout.cycle(0, -1, 9) == 8 && ScreenLayout.cycle(8, 1, 9) == 0, "Ctrl+Tab");
        check(ScreenLayout.scroll(40, Integer.MAX_VALUE, 100, 8) == 92 &&
            ScreenLayout.scroll(40, -41, 100, 8) == 0 && ScreenLayout.scroll(90, 0, 2, 8) == 0, "scroll and resize");
        String face = "\ud83d\ude00";
        var input = new UiText();
        String mixed = "a" + face + " b";
        input.select(mixed, 3, 2);
        check(input.selection(mixed).equals(face) && input.position(mixed) == 2, "reverse selection");
        check(input.replace(mixed, "z").equals("az b") && input.caret == input.anchor, "replace");
        input.select(mixed, 3, 3);
        check(input.delete(mixed, false, false).equals("a b"), "remove one code point");
        input.arrow(mixed, true, true, true);
        check(input.selection(mixed).equals(face), "shift word");
        check(UiText.hit(mixed, 1.6, LayoutChecks::measure) == 3, "Unicode click");
        input.select(mixed, 99, 99);
        check(input.caret == mixed.length() && input.align(3, 6, 6, "left") == -3, "caret scrolling");
        check(input.align(3, 6, 0, "left") == 0, "scroll back");
        input.move(999, false);
        check(input.replace("a".repeat(999), face).length() == 999, "insert at limit");
        check(TextLayout.limit("a" + face, 2).equals("a"), "paste at length limit");
        check(TextLayout.caret("a" + face, 2) == 1 && TextLayout.caret(face, 2) == 2, "vertical caret movement");
        check(TextLayout.fit("abc", 1, s -> s.length() * 2).isEmpty(), "ellipsis too wide");
        check(TextLayout.fit(face + "ab", 2, LayoutChecks::measure).equals(face + "\u2026"), "safe prefix");
        check(TextLayout.tail("abc" + face, 2, LayoutChecks::measure).equals("c" + face), "textbox caret");
        check(TextLayout.wrap("a b\n\nc", 1, LayoutChecks::measure).equals(List.of("a", "b", "", "c")), "paragraphs");
        check(TextLayout.wrap("A\u00a72B", 1, LayoutChecks::measure).stream().noneMatch(s -> s.endsWith("\u00a7")), "format code");
        check(TextLayout.wrap(face, 0, LayoutChecks::measure).equals(List.of(face)), "progress on narrow lines");
        String longWord = face.repeat(32768);
        long[] measured = {0};
        var lines = TextLayout.wrap(longWord, 37, s -> {
            measured[0] += s.length();
            return s.codePointCount(0, s.length());
        });
        check(String.join("", lines).equals(longWord) && lines.stream().allMatch(s -> measure(s) <= 37 && s.length() % 2 == 0), "long word");
        check(measured[0] < longWord.length() * 25L, "bounded line probes");
        System.out.println("Layout checks passed: " + cases + " panels, tabs, dropdowns, scrolling and UTF-16 boundaries");
    }

    static void tabAndToggle() {
        check(UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_TAB, false, false), "Tab");
        check(UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, false, false), "Space");
    }

    static void previousControl() {
        check(UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_TAB, false, true), "Shift Tab");
    }

    static void checkDropdown(LuaScript sc, java.util.ArrayDeque<?> queue) throws Exception {
        var menu = new UiApi.El(22, sc, "Dropdown");
        menu.options = new String[]{"one", "two", "three"};
        var open = UiApi.class.getDeclaredField("openDropdown");
        open.setAccessible(true);
        open.set(null, menu);
        try {
            UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_HOME, false, false);
            UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN, false, false);
            UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, false, false);
            var selection = (Object[]) queue.removeFirst();
            check(open.get(null) == null && menu.selected.equals("two") &&
                selection[2].equals("select") && selection[4].equals(2d), "keyboard dropdown one-based index");
            open.set(null, menu);
            UiApi.key(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, false, false);
            check(open.get(null) == null && queue.isEmpty(), "Escape should cancel selection");
        } finally { UiApi.forgetInput(); }
    }

    private static double measure(String text) {
        String plain = text.replaceAll("\u00a7.", "");
        return plain.codePointCount(0, plain.length());
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
