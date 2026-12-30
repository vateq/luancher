import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Execute the actual editor conversions in independent Lua 5.1 states against identical fixtures. */
class Translations {
    static final Path TEMP = Path.of("lua-mod/build/tmp/lua-offline");
    static final Path TESTS = Path.of("tools/tests/lua");
    static final Path SCRIPTS = Path.of("launcher-app/resources/scripts");
    static final List<String> SUFFIXES = List.of("", ".back.lua", ".blocks.lua", ".blocks-back.lua", ".back-blocks.lua", ".mpy", ".blocks.mpy");
    static String fixture;

    static String observe(String file, String variant, String suffix) throws Exception {
        boolean example = file.startsWith("example-");
        Path input = suffix.isEmpty() && !example ? SCRIPTS.resolve(file) : TEMP.resolve(file + suffix);
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            lua.push(variant);
            lua.setGlobal("VARIANT");
            lua.push(example ? file : "scripts/" + file);
            lua.setGlobal("TEST_NAME");
            String code = Files.readString(input);
            lua.push(suffix.endsWith(".mpy") ? dev.luancher.mod.PyTranspiler.toLua(code) : code);
            lua.setGlobal("TEST_CODE");
            lua.push(true);
            lua.setGlobal("TRANSLATION");
            lua.push(suffix.endsWith(".mpy"));
            lua.setGlobal("MPY_CODE");
            lua.run(fixture);
            lua.getGlobal("OBSERVED");
            return lua.toString(-1);
        }
    }

    static String difference(String a, String b) {
        int n = 0;
        while (n < Math.min(a.length(),b.length()) && a.charAt(n)==b.charAt(n)) n++;
        int from = Math.max(0,n-16);
        return (a.substring(from,Math.min(n+54,a.length())) + " vs " + b.substring(from,Math.min(n+54,b.length()))).replace('\n','|');
    }

    public static void main(String[] args) throws Exception {
        fixture = Files.readString(TESTS.resolve("mock.lua")) + "\n" + Files.readString(TESTS.resolve("widgets.lua"))
              + "\n" + Files.readString(TESTS.resolve("trace.lua")) + "\n"
              + Files.readString(TESTS.resolve("lifecycle.lua")) + "\nfinish()";
        int failed = 0, total = 0;
        for (String file : Files.readAllLines(TEMP.resolve("roundtrip.txt"))) {
            if (args.length > 0 && !List.of(args).contains(file)) continue;
            for (String variant : List.of("world","menu")) {
                String original = observe(file, variant, "");
                for (String suffix : SUFFIXES.subList(1, SUFFIXES.size())) {
                    total++;
                    try {
                        var output = observe(file,variant,suffix);
                        if (!output.equals(original)) throw new IllegalStateException(difference(original,output));
                    } catch (RuntimeException e) {
                        failed++;
                        System.err.println("DIFF " + file + suffix + " " + variant + " " + e.getMessage().split("\n")[0]);
                    }
                }
            }
        }
        System.out.printf("Translation comparisons: %d/%d (scripts and examples, world and menu)%n", total-failed,total);
        if (total == 0 || failed != 0) throw new AssertionError("Translation behavior changed");
    }
}
