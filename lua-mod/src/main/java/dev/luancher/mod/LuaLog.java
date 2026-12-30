package dev.luancher.mod;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** Ring buffer behind the F9 console. Every entry is also written to the game log (visible in the launcher). */
public final class LuaLog {
    public enum Level { INFO, WARN, ERROR, INPUT }

    public record Entry(String time, Level level, String source, String text, long seq) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("Luancher");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX = 1500;
    private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();
    private static final Map<Long, Long> REPEATS = new HashMap<>();
    private static boolean countChanged;
    private static long lastCountRefresh;
    private static int version;
    private static long seq;

    private LuaLog() {}

    /** Set while a script logs from its own OnConsoleLog handler: that line is not sent to the handlers again. */
    static final ThreadLocal<Boolean> QUIET = ThreadLocal.withInitial(() -> false);

    public static void add(Level level, String source, String text) {
        publish(level, source, text);
    }

    /** Returns the first row of the message, so a repeated traceback can update just its heading. */
    static long publish(Level level, String source, String text) {
        long first = add0(level, source, text);
        if (text == null) text = "nil";
        LuancherApi.onLog(level, source, text);
        if (level != Level.INPUT && !QUIET.get()) {
            String lv = switch (level) { case WARN -> "warn"; case ERROR -> "error"; default -> "print"; };
            ScriptManager.broadcast("consolelog", text, lv, source);
        }
        return first;
    }

    /** Log directly to F9 and the game log. Broadcasting here would overflow the same queue again. */
    static void queueOverflow(String source, int limit) {
        add0(Level.WARN, source, "Event queue full (" + limit + "). New events are being dropped. This warning appears once per execution.");
    }

    static void engineFailure(String feature, Throwable failure) {
        var trace = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(trace));
        add0(Level.ERROR, "Luancher", feature + " failed. Disabled until Clear.\n" + trace);
    }

    static long local(Level level, String source, String text) { return add0(level, source, text); }

    private static synchronized long add0(Level level, String source, String text) {
        long first = seq + 1;
        if (text == null) text = "nil";
        String time = LocalTime.now().format(TIME);
        for (String line : text.split("\n", -1)) {
            int from = 0;
            // Keep the entire first error while retaining the existing bound on individual rows.
            if (level == Level.ERROR) {
                while (line.length() - from > 2000) {
                    int end = from + 2000;
                    if (Character.isHighSurrogate(line.charAt(end - 1))) end--;
                    append(time, level, source, line.substring(from, end));
                    from = end;
                }
            } else if (line.length() > 2000) line = line.substring(0, 2000) + "…";
            append(time, level, source, line.substring(from));
        }
        version++;
        String msg = "[" + source + "] " + text;
        switch (level) {
            case WARN -> LOGGER.warn(msg);
            case ERROR -> LOGGER.error(msg);
            default -> LOGGER.info(msg);
        }
        return first;
    }

    private static void append(String time, Level level, String source, String line) {
        ENTRIES.addLast(new Entry(time, level, source, line.replace("\t", "    "), ++seq));
        if (ENTRIES.size() > MAX) REPEATS.remove(ENTRIES.removeFirst().seq());
    }

    /** A cleared or evicted traceback needs to be printed in full again. */
    static synchronized long repeat(long first) {
        if (ENTRIES.isEmpty() || first < ENTRIES.getFirst().seq() || first > seq) return 0;
        countChanged = true;
        return REPEATS.compute(first, (k, n) -> n == null ? 2L : n + 1);
    }

    private static Entry counted(Entry e) {
        if (REPEATS.isEmpty()) return e;
        Long n = REPEATS.get(e.seq());
        return n == null ? e : new Entry(e.time(), e.level(), e.source(), "[x" + n + "] " + e.text(), e.seq());
    }

    public static void info(String source, String text) { add(Level.INFO, source, text); }
    public static void warn(String source, String text) { add(Level.WARN, source, text); }
    public static void error(String source, String text) { add(Level.ERROR, source, text); }

    public static synchronized List<Entry> snapshot() { return since(0); }
    static synchronized long sequence() { return seq; }

    public static synchronized int version() {
        // F9 rewraps the entire visible history on a version change. Coalesce count-only refreshes.
        if (countChanged && System.nanoTime() - lastCountRefresh >= 250_000_000L) {
            lastCountRefresh = System.nanoTime();
            countChanged = false;
            version++;
        }
        return version;
    }

    /** Fetch only the rows visible in the editor, without copying the entire ring each frame. */
    static synchronized List<Entry> recent(String source, int limit, long after) {
        List<Entry> entries = new ArrayList<>();
        for (var it = ENTRIES.descendingIterator(); it.hasNext() && entries.size() < limit;) {
            Entry entry = it.next();
            if (entry.seq() <= after) break;
            if (entry.source().equals(source)) entries.add(counted(entry));
        }
        return entries.reversed();
    }

    /** Entries with a sequence number above {@code after} (for the launcher bridge). */
    public static synchronized List<Entry> since(long after) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) if (e.seq() > after) out.add(counted(e));
        return out;
    }
    public static synchronized void clear() { ENTRIES.clear(); REPEATS.clear(); countChanged = false; version++; }
}
