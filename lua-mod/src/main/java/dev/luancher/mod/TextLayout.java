package dev.luancher.mod;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/** Width calculations shared by the console, tree and Lua UI. Offsets are UTF-16 indices. */
final class TextLayout {
    private static final String ELLIPSIS = "\u2026";

    static int caret(CharSequence text, int column) {
        int i = Math.clamp(column, 0, text.length());
        return i > 0 && i < text.length() && Character.isLowSurrogate(text.charAt(i)) ? i - 1 : i;
    }

    static String limit(String text, int length) {
        if (text.length() <= length) return text;
        int n = Math.max(0, length);
        if (n > 0 && Character.isHighSurrogate(text.charAt(n - 1))) n--;
        return text.substring(0, n);
    }

    private static int boundary(String s, int start, int end) {
        if (end < s.length() && end > start && Character.isLowSurrogate(s.charAt(end))) end--;
        if (end < s.length() && end > start && s.charAt(end - 1) == '\u00a7') end--;
        return end;
    }

    // Grow the probe from the current line, never repeatedly measuring the entire remaining paragraph.
    private static int prefix(String s, int start, double width, ToDoubleFunction<String> measure) {
        int lo = start, hi = start + Math.min(32, s.length() - start);
        while (measure.applyAsDouble(s.substring(start, boundary(s, start, hi))) <= width) {
            if (hi == s.length()) return hi;
            lo = hi;
            hi += Math.min(hi - start, s.length() - hi);
        }
        while (hi > lo + 1) {
            int mid = (lo + hi) >>> 1;
            if (measure.applyAsDouble(s.substring(start, boundary(s, start, mid))) <= width) lo = mid;
            else hi = mid;
        }
        return boundary(s, start, lo);
    }

    static String fit(String s, int width, ToDoubleFunction<String> measure) {
        if (width <= 0) return "";
        if (prefix(s, 0, width, measure) == s.length()) return s;
        double room = width - measure.applyAsDouble(ELLIPSIS);
        if (room < 0) return "";
        return s.substring(0, prefix(s, 0, room, measure)) + ELLIPSIS;
    }

    static String tail(String s, double width, ToDoubleFunction<String> measure) {
        if (width <= 0) return "";
        int low = 0, high = s.length();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (measure.applyAsDouble(s.substring(boundary(s, 0, mid))) <= width) high = mid;
            else low = mid + 1;
        }
        return s.substring(boundary(s, 0, low));
    }

    static List<String> wrap(String text, int width, ToDoubleFunction<String> measure) {
        List<String> lines = new ArrayList<>();
        for (String s : text.split("\n", -1)) {
            if (s.isEmpty()) lines.add("");
            for (int i = 0; i < s.length();) {
                int end = prefix(s, i, Math.max(0, width), measure);
                if (end <= i) {
                    end = s.offsetByCodePoints(i, 1);
                    if (s.charAt(i) == '\u00a7' && end < s.length()) end = s.offsetByCodePoints(end, 1);
                }
                int cut = end;
                if (end < s.length()) {
                    while (cut > i && s.charAt(cut) != ' ') cut--;
                    if (cut == i) cut = end;
                }
                lines.add(s.substring(i, cut));
                i = cut < s.length() && s.charAt(cut) == ' ' ? cut + 1 : cut;
            }
        }
        return lines;
    }
}
