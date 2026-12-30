import party.iroiro.luajava.lua51.Lua51;
import party.iroiro.luajava.JFunction;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Execute only the checked-in documentation examples. A fresh VM owns the mock resources until Clear. */
class Docs {
    public static void main(String[] args) throws Exception {
        Path tests = Path.of("tools/tests");
        String host = "";
        for (String file : new String[]{"lua/mock.lua", "lua/widgets.lua", "packets/docs.lua", "lua/docs-reads.lua", "lua/docs-workflows.lua", "lua/docs.lua"})
            host += Files.readString(tests.resolve(file)) + "\n";
        var input = new BufferedReader(new InputStreamReader(System.in, UTF_8));
        int passed = 0, failed = 0;
        for (String line; (line = input.readLine()) != null;) {
            if (line.startsWith("\uFEFF")) line = line.substring(1);
            String[] parts = line.split("\t", 2);
            try (Lua51 lua = new Lua51()) {
                lua.openLibraries();
                // Follow UiApi.set for both boolean and numeric Value payloads.
                lua.push((JFunction) state -> {
                    state.push(state.isBoolean(1) ? state.toBoolean(1) : state.toNumber(1) != 0);
                    return 1;
                });
                lua.setGlobal("TOGGLE_VALUE");
                lua.push(parts[0]);
                lua.setGlobal("CASE");
                lua.push(new String(Base64.getDecoder().decode(parts[1]), UTF_8));
                lua.setGlobal("TEST_CODE");
                lua.run(host);
                passed++;
            } catch (RuntimeException e) {
                System.err.println("FAIL " + parts[0] + "\n" + e);
                failed++;
            }
        }
        System.out.printf("Execute to Clear: %d passed, %d failed%n", passed, failed);
        if (failed > 0 || passed == 0 || passed != Integer.parseInt(args[0])) System.exit(1);
    }
}
