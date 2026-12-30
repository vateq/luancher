package dev.luancher.mod;

import java.util.function.ToDoubleFunction;

/** Single-line TextBox selection. Internally UTF-16, externally one-based Unicode insertion positions. */
final class UiText {
    int caret, anchor;
    float scroll;

    int left() { return Math.min(caret, anchor); }
    int right() { return Math.max(caret, anchor); }
    String selection(String text) { return text.substring(left(), right()); }
    int position(String text) { return text.codePointCount(0, caret) + 1; }
    int start(String text) { return text.codePointCount(0, anchor) + 1; }

    private static int offset(String text, int index) {
        return text.offsetByCodePoints(0, Math.clamp(index - 1, 0, text.codePointCount(0, text.length())));
    }

    void select(String text, int from, int to) {
        anchor = offset(text, from);
        caret = offset(text, to);
    }

    void move(int pos, boolean shift) {
        caret = pos;
        if (!shift) anchor = caret;
    }

    private int step(String text, boolean forward) {
        if (forward) return caret == text.length() ? caret : text.offsetByCodePoints(caret, 1);
        return caret == 0 ? 0 : text.offsetByCodePoints(caret, -1);
    }

    void arrow(String text, boolean forward, boolean shift, boolean ctrl) {
        if (!shift && anchor != caret && !ctrl) {
            move(forward ? right() : left(), false);
            return;
        }
        if (!ctrl) move(step(text, forward), shift);
        else {
            while (forward ? caret < text.length() : caret > 0) {
                if (!Character.isWhitespace(forward ? text.codePointAt(caret) : text.codePointBefore(caret))) break;
                caret = step(text, forward);
            }
            while (forward ? caret < text.length() : caret > 0) {
                if (Character.isWhitespace(forward ? text.codePointAt(caret) : text.codePointBefore(caret))) break;
                caret = step(text, forward);
            }
            move(caret, shift);
        }
    }

    String delete(String text, boolean forward, boolean ctrl) {
        if (anchor == caret) {
            if (ctrl) move(forward ? text.length() : 0, true);
            else move(step(text, forward), true);
        }
        return replace(text, "");
    }

    String replace(String text, String input) {
        int a = left(), b = right();
        String value = TextLayout.limit(input.replace("\r", "").replace("\n", " "), 1000 - text.length() + b - a);
        if (!input.isEmpty() && value.isEmpty()) return text;
        move(a + value.length(), false);
        return text.substring(0, a) + value + text.substring(b);
    }

    float align(float width, float full, float before, String alignment) {
        if (full < width) {
            scroll = 0;
            return switch (alignment) {
                case "right" -> width - full;
                case "center" -> (width - full) / 2;
                default -> 0;
            };
        }
        scroll = Math.clamp(scroll, before - width, before);
        scroll = Math.clamp(scroll, 0, full - width);
        return -scroll;
    }

    static int hit(String text, double x, ToDoubleFunction<String> measure) {
        if (x <= 0) return 0;
        int lo = 0, hi = text.length();
        while (lo < hi) {
            int mid = TextLayout.caret(text, (lo + hi) >>> 1);
            int next = text.offsetByCodePoints(mid, 1);
            double center = (measure.applyAsDouble(text.substring(0, mid)) + measure.applyAsDouble(text.substring(0, next))) / 2;
            if (center <= x) lo = next;
            else hi = mid;
        }
        return lo;
    }
}
