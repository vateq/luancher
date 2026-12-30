import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Optional Execute benchmark. Only ignored test data is split, never the live Lua assets. */
class LayoutProbe {
    static final Path TEMP = Path.of("lua-mod/build/tmp/lua-offline");
    static final String MOCK = """
        local files = "lua-mod/build/tmp/lua-offline/"
        local function resource(name)
          if name=="services" and MODE=="joined" then
            return table.concat({read(files.."part_a"),read(files.."part_b"),read(files.."part_c"),read(files.."part_d")})
          end
          return read(root..name..".lua")
        end
        local prelude = read(root.."prelude.lua")
        if MODE=="separate" then
          prelude = prelude:gsub('"services", "ui"', '"part_a", "part_b", "part_c", "part_d", "ui"')
        end
        native("resource",function(name)
          if name:match("^part_") then return "local I = ...\\n"..read(files..name) end
          return resource(name)
        end)
        dispatch = assert(rawload(prelude, "=prelude"))(N, "local x = 1\\nwaitTicks(x)\\nerror('probe')","probe.lua",false)
        dispatch("tick")
        function verifyLine()
          dispatch("tick")
          assert(errors[1]:find("probe.lua:3:",1,true),errors[1])
        end
        """;

    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of("lua-mod/src/main/resources/assets/luancher/lua/services.lua"));
        String fixture = Files.readString(Path.of("tools/tests/lua/mock.lua")) + "\n" + MOCK;
        int[] cuts = {0, source.indexOf("-- ModelService objects"), source.indexOf("-- Native world queries"),
            source.indexOf("-- Observe only the synchronous"), source.length()};
        for (int i = 0; i < 4; i++) Files.writeString(TEMP.resolve("part_" + (char)('a'+i)), source.substring(cuts[i], cuts[i+1]));
        double[][] times = new double[2][31];
        for (int pair = -5; pair < times[0].length; pair++) {
            for (int pass = 0; pass < 2; pass++) {
                int mode = pass ^ (pair & 1);
                long start = System.nanoTime();
                try (Lua51 lua = new Lua51()) {
                    lua.openLibraries();
                    lua.push(mode==0 ? "single" : "joined");
                    lua.setGlobal("MODE");
                    lua.run(fixture);
                    if (pair >= 0) times[mode][pair] = (System.nanoTime() - start) / 1e6;
                    lua.run("verifyLine()");
                }
            }
        }
        for (int i=0; i<2; i++) {
            Arrays.sort(times[i]);
            System.out.printf(Locale.ROOT,"%s 31 runs, median %.3f ms, p90 %.3f ms, probe.lua:3%n",
                i==0 ? "single" : "joined",times[i][15],times[i][27]);
        }
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            lua.run("MODE='separate'");
            try { lua.run(fixture); System.out.println("Separate Lua files loaded"); }
            catch (RuntimeException e) { System.out.println("Separate chunks: " + e.getMessage()); }
        }
    }
}
