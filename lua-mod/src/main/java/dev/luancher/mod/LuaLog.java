package dev.luancher.mod;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;

/** Ring buffer behind the F9 console. Every entry is also written to the game log (visible in the launcher). */
public final class LuaLog {
    public enum Level { INFO, WARN, ERROR, INPUT }

    public record Entry(String time, Level level, String source, String text, long seq) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("Luancher");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX = 1500;
    private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();
    private static int version;
    private static long seq;

    private LuaLog() {}

    /** Set while a script logs from its own OnConsoleLog handler: that line is not sent to the handlers again. */
    static final ThreadLocal<Boolean> QUIET = ThreadLocal.withInitial(() -> false);

    public static void add(Level level, String source, String text) {
        add0(level, source, text);
        if (text == null) text = "nil";
        LuancherApi.onLog(level, source, text);
        if (level != Level.INPUT && !QUIET.get()) {
            String lv = switch (level) { case WARN -> "warn"; case ERROR -> "error"; default -> "print"; };
            ScriptManager.broadcast("consolelog", text, lv, source);
        }
    }

    private static synchronized void add0(Level level, String source, String text) {
        if (text == null) text = "nil";
        for (String line : text.split("\n", -1)) {
            if (line.length() > 2000) line = line.substring(0, 2000) + "…";
            ENTRIES.addLast(new Entry(LocalTime.now().format(TIME), level, source, line.replace("\t", "    "), ++seq));
            if (ENTRIES.size() > MAX) ENTRIES.removeFirst();
        }
        version++;
        String msg = "[" + source + "] " + text;
        switch (level) {
            case WARN -> LOGGER.warn(msg);
            case ERROR -> LOGGER.error(msg);
            default -> LOGGER.info(msg);
        }
    }

    public static void info(String source, String text) { add(Level.INFO, source, text); }
    public static void warn(String source, String text) { add(Level.WARN, source, text); }
    public static void error(String source, String text) { add(Level.ERROR, source, text); }

    public static synchronized List<Entry> snapshot() { return new ArrayList<>(ENTRIES); }
    public static synchronized int version() { return version; }

    /** Entries with a sequence number above {@code after} (for the launcher bridge). */
    public static synchronized List<Entry> since(long after) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) if (e.seq() > after) out.add(e);
        return out;
    }
    public static synchronized void clear() { ENTRIES.clear(); version++; }
}
