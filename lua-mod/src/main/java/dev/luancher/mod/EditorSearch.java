package dev.luancher.mod;

import java.util.List;
import java.util.regex.Pattern;

/** Literal search with wrap-around. Memory usage is independent of the number of matches. */
final class EditorSearch {
    private EditorSearch() {}

    record Match(int line, int column, int ordinal, int count) {}

    record Replacement(String text, int count) {}

    static Replacement replaceAll(String text, String query, String value) {
        if (query.isEmpty()) return new Replacement(text, 0);
        var matches = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
        int count = 0;
        long size = text.length();
        while (matches.find()) {
            size += value.length() - (matches.end() - matches.start());
            if (size > Math.max(8_388_608, text.length())) throw new IllegalArgumentException("Result would exceed 8 Mi characters");
            count++;
        }
        return new Replacement(matches.replaceAll(java.util.regex.Matcher.quoteReplacement(value)), count);
    }

    static Match find(List<? extends CharSequence> lines, String query, int line, int column, int direction) {
        if (lines.isEmpty() || query.isEmpty()) return null;
        var matcher = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher("");
        int total = 0, selected = 0, row = 0, col = 0;
        int firstRow = -1, firstCol = 0, lastRow = -1, lastCol = 0;
        for (int i = 0; i < lines.size(); i++) {
            matcher.reset(lines.get(i));
            while (matcher.find()) {
                int start = matcher.start();
                total++;
                if (firstRow < 0) { firstRow = i; firstCol = start; }
                lastRow = i;
                lastCol = start;
                boolean before = i < line || (i == line && start < column);
                boolean after = i > line || (i == line && start > column);
                if (direction < 0 ? before : selected == 0 && (direction == 0 ? !before : after)) {
                    selected = total;
                    row = i;
                    col = start;
                }
            }
        }
        if (total == 0) return null;
        if (selected > 0) return new Match(row, col, selected, total);
        return direction < 0 ? new Match(lastRow, lastCol, total, total) : new Match(firstRow, firstCol, 1, total);
    }
}
