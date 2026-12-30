package dev.luancher.mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class ScriptFileChecks {
    private interface Operation { void run() throws IOException; }

    private static void reject(Operation op) {
        try { op.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Expected script path rejection");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    static void run() throws IOException {
        var temp = Files.createTempDirectory(Path.of("."), "OneDrive - \u0141\u00f3d\u017a ");
        var scripts = temp.resolve("scripts");
        var disk = new ScriptFiles(scripts);
        var outside = temp.resolve("outside.lua");
        var hard = scripts.resolve("autorun/linked.lua");
        var soft = scripts.resolve("link");
        var source = "mods/\u017c\u00f3\u0142w.mlua";
        String code = "print('\u0141\u00f3d\u017a')\r\n";
        try {
            disk.mkdir("");
            disk.mkdir("autorun");
            disk.write(source, code, true);
            check(disk.readIfPresent(source).equals(code), "Unicode path and CRLF");
            reject(() -> disk.write(source, "overwrite", true));
            disk.copy("mods", "copy");
            check(disk.readIfPresent("copy/" + Path.of(source).getFileName()).equals(code), "copy folder");
            disk.move("copy", "new/renamed");
            disk.write("new/.old/save.py", code, false);
            check(disk.scan("", 8, false).stream().noneMatch(e -> e.rel().contains(".old")), "hidden backup");
            disk.delete("new/.old/save.py");
            reject(() -> disk.delete("AutoRun"));
            reject(() -> disk.move("autorun", "else"));
            reject(() -> disk.delete(""));
            for (String bad : new String[]{"../outside.lua", "a/../outside", "a\\..\\x", "/bad", "//host/share",
                    "NUL.lua", "d:/file", "x:stream", "folder./x", "bad /x", "./autorun", "mods//x"})
                reject(() -> disk.child(bad));
            check(ScriptFiles.cloud(0x9000001a) && ScriptFiles.cloud(0x9000f01a) && !ScriptFiles.cloud(0xa0000003)
                && !ScriptFiles.cloud(0xa000000c), "cloud, junction and symlink tags");

            Files.writeString(outside, "original");
            Files.createLink(hard, outside);
            reject(() -> disk.readIfPresent("autorun/linked.lua"));
            reject(() -> disk.write("autorun/linked.lua", "bad", false));
            reject(() -> disk.copy("autorun", "unsafe"));
            reject(() -> disk.delete("autorun/linked.lua"));
            check(disk.scan("", 8, false).stream().noneMatch(e -> e.name().equals("linked.lua")), "unsafe autorun");
            check(Files.notExists(scripts.resolve("unsafe")), "partial recursive copy");
            Files.delete(hard);
            try { Files.createSymbolicLink(soft, temp.toAbsolutePath()); }
            catch (IOException | UnsupportedOperationException denied) { /* Optional on Windows. */ }
            if (Files.isSymbolicLink(soft)) {
                reject(() -> disk.readIfPresent("link/outside.lua"));
                reject(() -> disk.mkdir("link/sub"));
                reject(() -> disk.move(source, "link/moved"));
            }
            check(Files.readString(outside).equals("original"), "external file modified");
        } finally {
            Files.deleteIfExists(soft);
            try (var tree = Files.walk(temp)) {
                for (Path path : tree.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        Path fixture = Path.of("script-junction-test");
        if (Files.isDirectory(fixture.resolve("scripts/alias"))) {
            var linked = new ScriptFiles(fixture.resolve("scripts"));
            reject(() -> linked.resolve("alias/outside.lua"));
            reject(() -> linked.mkdir("alias/nested"));
            reject(() -> new ScriptFiles(fixture.resolve("scripts/alias")).resolve(""));
            check(linked.scan("", 8, false).isEmpty(), "junction leaked into file tree");
            System.out.println("Script junction checks passed");
        }
        System.out.println("Script directory checks passed: Unicode, nested operations, hard links and system folders");
    }
}
