package dev.luancher.mod;

import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static dev.luancher.mod.ExecutionChecks.check;

/** Call the editor's actual edit operations directly. No screen, input, clipboard or game startup. */
final class EditorBreakpointChecks {
    private static final String NAME = "edit.lua";
    private static final String SOURCE = "a()\n  b()\nc()\nd()";
    private static final String BREAKS = "[{\"line\":2,\"condition\":\"i == 2\"},3,{\"line\":4,\"condition\":\"flag\"}]";
    private final CodeEditor editor = new CodeEditor(NAME);

    private Object invoke(String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            types[i] = args[i] instanceof Boolean ? boolean.class : args[i] instanceof Integer ? int.class : String.class;
        }
        var method = CodeEditor.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(editor, args);
    }

    private Debugger.Points points() throws Exception { return (Debugger.Points) invoke("breakpoints"); }

    private void verify(int conditional, int ordinary, int flag) throws Exception {
        var current = points();
        var expected = new java.util.HashSet<Integer>();
        for (int line : new int[]{conditional, ordinary, flag}) if (line > 0) expected.add(line);
        check(current.lines().equals(expected), "expected " + expected + ", got " + current.lines() + " for " + editor.code());
        check(current.conditions().size() == (conditional > 0 ? 1 : 0) + (flag > 0 ? 1 : 0), "condition count");
        if (conditional > 0) check(BreakpointCondition.parse("i == 2").equals(current.conditions().get(conditional)), "condition moved");
        if (flag > 0) check(BreakpointCondition.parse("flag").equals(current.conditions().get(flag)), "flag moved");
    }

    private void edit(String name, Object... args) throws Exception {
        invoke("snapshot", false);
        invoke(name, args);
    }

    private void exercise(Path file) throws Exception {
        editor.setBounds(0, 0, 500, 300);
        Debugger.configure(NAME, JsonParser.parseString(BREAKS).getAsJsonArray());
        var original = Debugger.points(NAME);
        invoke("moveCaret", 1, 2, false);
        edit("newline");
        verify(3, 4, 5);
        check(Debugger.points(NAME) == original, "unsaved draft changed the live debugger");
        check(editor.save() && Debugger.points(NAME) == points(), "saved shifts");
        check(Files.readString(file).equals("a()\r\n  \r\n  b()\r\nc()\r\nd()"), "save must preserve CRLF");
        invoke("undoEdit", false);
        verify(2, 3, 4);
        check(editor.code().equals(SOURCE), "undo source");
        check(editor.save() && Debugger.points(NAME) == original, "undo after save");
        invoke("undoEdit", true);
        verify(3, 4, 5);
        invoke("undoEdit", false);

        invoke("moveCaret", 1, 5, false);
        edit("duplicateLine");
        verify(2, 4, 5);
        edit("cutLine");
        verify(2, 3, 4);
        edit("cutLine");
        verify(2, 0, 3);
        invoke("undoEdit", false);
        verify(2, 3, 4);

        // Delete a complete line plus its newline. The next statement retains its own point.
        invoke("moveCaret", 1, 0, false);
        invoke("moveCaret", 2, 0, true);
        edit("deleteSelection");
        verify(0, 2, 3);
        invoke("undoEdit", false);
        verify(2, 3, 4);

        // A multi-line paste replaces rows and shifts the suffix exactly once.
        invoke("moveCaret", 0, 0, false);
        invoke("moveCaret", 2, 0, true);
        edit("insert", "first()\nsecond()\nthird()\n");
        verify(0, 4, 5);
        invoke("undoEdit", false);
        verify(2, 3, 4);

        // Merge marked statements, then undo the collision and restore both predicates.
        edit("replace", 1, 5, 3, 0, "");
        verify(2, 0, 0);
        invoke("undoEdit", false);
        verify(2, 3, 4);
        edit("replace", 0, 3, 1, 0, "");
        verify(1, 2, 3);
        invoke("undoEdit", false);

        edit("replace", 0, 0, 3, 3, "");
        verify(0, 0, 0);
        check(editor.save() && Debugger.points(NAME).lines().isEmpty(), "save after removing all lines");
        invoke("undoEdit", false);
        verify(2, 3, 4);
        check(editor.save() && Debugger.points(NAME).conditions().size() == 2, "undo a saved empty file");

        // A bridge write between local editing and save must not be overwritten, even by older undo entries.
        edit("replace", 0, 0, 0, 0, "\n");
        var stale = points();
        Debugger.configure(NAME, JsonParser.parseString("[{\"line\":1,\"condition\":\"newer\"}]").getAsJsonArray());
        Debugger.publish(NAME, original, stale);
        invoke("undoEdit", false);
        check(editor.save() && Debugger.points(NAME).lines().equals(Set.of(1))
            && Debugger.points(NAME).conditions().get(1).variable().equals("newer"), "bridge priority");
        Debugger.clearAll();
        invoke("undoEdit", true);
        check(points().lines().isEmpty(), "undo revived a cleared breakpoint");
    }

    private int caret() throws Exception {
        var line = CodeEditor.class.getDeclaredField("cl");
        line.setAccessible(true);
        return line.getInt(editor);
    }

    private void firstRun(Path file) throws Exception {
        editor.setBounds(0, 0, 360, 240);
        editor.run();
        var first = editor.script();
        for (int i = 0; i < 10; i++) first.tick();
        check(first.status() == LuaScript.Status.FINISHED && LuaLog.recent(NAME, 4, first.logStart).stream()
            .anyMatch(row -> row.text().equals("Hello from Luancher!")), "first result");
        check(NameEdit.content("autorun/idle.lua").equals("-- idle.lua\n\n")
            && NameEdit.content("libraries/test.lua").contains("return M"), "autorun or module template");
        edit("replace", 0, 0, 2, 0, "local x = 1\nlocal = x");
        invoke("moveCaret", 0, 0, false);
        editor.run();
        check(caret() == 1 && editor.script().status() == LuaScript.Status.ERROR
            && CodeEditor.errorSummary(editor.script()).startsWith("Line 2 (F8)"), "syntax jump");
        edit("replace", 1, 0, 1, 9, "waitTicks(1)\nerror('boom')");
        invoke("moveCaret", 0, 0, false);
        editor.run();
        editor.script().tick();
        invoke("followError");
        check(caret() == 0, "early jump");
        editor.script().tick();
        invoke("followError");
        check(caret() == 2 && CodeEditor.errorSummary(editor.script()).equals("Line 3 (F8)  boom"), "runtime jump");
        invoke("moveCaret", 0, 0, false);
        invoke("followError");
        check(caret() == 0, "repeated jump");
        edit("replace", 2, 0, 2, 13, "print(x + 1)");
        editor.run();
        var fixed = editor.script();
        for (int i = 0; i < 10; i++) fixed.tick();
        var rows = LuaLog.recent(NAME, 25, fixed.logStart);
        check(!editor.modified() && Files.readString(file).contains("print(x + 1)") && fixed.status() == LuaScript.Status.FINISHED
            && CodeEditor.errorSummary(fixed) == null && rows.stream().noneMatch(r -> r.level() == LuaLog.Level.ERROR)
            && rows.stream().anyMatch(r -> r.text().equals("2")), "rerun kept old errors or failed to save");
        edit("replace", 2, 0, 2, 12, "error('late')");
        editor.run();
        invoke("moveCaret", 0, 0, false);
        editor.script().tick();
        editor.script().tick();
        invoke("followError");
        check(caret() == 0, "late failure stole caret");
        check(LuaScript.sourceLine("one.lua", "libraries/one.lua:1: bad\n    one.lua:12: caller") == 11, "module suffix collision");
    }

    static void run() throws Exception {
        Path root = Files.createTempDirectory(Path.of(".").toAbsolutePath().normalize(), "editor-");
        Path scripts = root.resolve("scripts"), file = scripts.resolve(NAME);
        var loader = FabricLoader.getInstance();
        var gameDir = loader.getClass().getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        var previous = gameDir.get(loader);
        var config = ClientConfig.get();
        boolean smooth = config.smoothFont;
        try {
            gameDir.set(loader, root);
            config.smoothFont = false;
            Files.createDirectory(scripts);
            Files.writeString(file, SOURCE.replace("\n", "\r\n"));
            new EditorBreakpointChecks().exercise(file);
            Debugger.clearAll();
            Files.writeString(file, NameEdit.content(NAME));
            new EditorBreakpointChecks().firstRun(file);
            System.out.println("First script passed: starter output, syntax and runtime jump, fix, save and execute");
        } finally {
            config.smoothFont = smooth;
            gameDir.set(loader, previous);
            Debugger.clearAll();
            Files.deleteIfExists(file);
            Files.deleteIfExists(scripts);
            Files.deleteIfExists(root);
        }
        System.out.println("Editor breakpoint checks passed: split, merge, duplicate, cut, paste, undo/redo, save and bridge changes");
    }
}
