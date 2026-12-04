package dev.luancher.mod;

import java.util.Locale;

/**
 * Which language a script file is, from its name. Every language has a plain and an "m" extension:
 * blocks: .mblock, .block (and the old .blocks.lua); Lua: .mlua, .lua; Python (PyCode): .mpy, .py.
 */
final class ScriptKinds {
    private ScriptKinds() {}

    static final int NONE = -1, BLOCKS = 0, LUA = 1, PYTHON = 2;
    /** Longest first, so ".blocks.lua" wins over ".lua". */
    private static final String[] EXT = {".blocks.lua", ".mblock", ".block", ".mlua", ".lua", ".mpy", ".py"};
    private static final int[] KIND = {BLOCKS, BLOCKS, BLOCKS, LUA, LUA, PYTHON, PYTHON};

    static int kind(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < EXT.length; i++) if (n.endsWith(EXT[i])) return KIND[i];
        return NONE;
    }

    /** The script extension of a name (".blocks.lua", ".mlua"...), or "" when it has none. */
    static String extension(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : EXT) if (n.endsWith(e)) return name.substring(name.length() - e.length());
        return "";
    }

    static String base(String name) { return name.substring(0, name.length() - extension(name).length()); }

    static boolean isBlocks(String name) { return kind(name) == BLOCKS; }

    static boolean isPython(String name) { return kind(name) == PYTHON; }

    /** True for files the game can run: Lua and blocks always, Python when PyCode is on. */
    static boolean runnable(String name) {
        int k = kind(name);
        return k == LUA || k == BLOCKS || (k == PYTHON && Addons.enabled("pycode"));
    }

    /** True for names the file tree shows (Python too, so a .py file is visible before PyCode is on). */
    static boolean script(String name) { return kind(name) != NONE; }

    /** Short tag for icons: "lua", "py", "blk" or "" for a name that is not a script (yet). */
    static String tag(String name) {
        return switch (kind(name)) {
            case LUA -> "lua";
            case PYTHON -> "py";
            case BLOCKS -> "blk";
            default -> "";
        };
    }
}
