import dev.luancher.mod.PyTranspiler;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/** Execute bounded, seeded programs under one mock host with a fresh global environment for each program. */
class Generated {
    public static void main(String[] args) throws Exception {
        Path tmp = Path.of("lua-mod/build/tmp/lua-offline");
        int compared = 0, programs = 0, failures = 0;
        try (Lua51 lua = new Lua51(); var rows = Files.newBufferedReader(tmp.resolve("generated.tsv"))) {
            lua.openLibraries();
            lua.run(Files.readString(Path.of("tools/tests/lua/mock.lua")) + """

                local scope, load, protected = setfenv, rawload, pcall
                boot("", "generated.mpy")
                function executeGenerated(source)
                  local called, result = 0, nil
                  local function record(value)
                    called, result = called+1, value
                  end
                  local fn, why=load(source, "=generated")
                  if not fn then return false,why end
                  scope(fn,setmetatable({recordResult=record},{__index=_G}))
                  local ok,err=protected(fn)
                  if not ok then return false,tostring(err) end
                  if called~=1 then return false,"Expected one result" end
                  if type(result)=="number" then return true,"number:"..string.format("%.17g",result) end
                  return true,type(result)..":"..tostring(result)
                end
                """);
            String expected = null, original = null;
            for (String line; (line = rows.readLine()) != null;) {
                String[] row = line.split("\t", -1);
                String source = new String(Base64.getDecoder().decode(row[2]), StandardCharsets.UTF_8);
                boolean baseline = row[1].startsWith("original");
                if (baseline) { programs++; original = source; }
                else compared++;
                String code = source;
                try {
                    if (row[1].endsWith(".mpy")) code = PyTranspiler.toLua(source);
                    lua.push(code);
                    lua.setGlobal("SOURCE");
                    lua.run("OK,VALUE=executeGenerated(SOURCE)");
                    lua.getGlobal("OK");
                    lua.getGlobal("VALUE");
                    String actual = lua.toString(-1);
                    boolean ok = lua.toBoolean(-2);
                    lua.pop(2);
                    if (!ok) throw new IllegalStateException(actual);
                    if (baseline) expected = actual;
                    else if (!expected.equals(actual))
                        throw new IllegalStateException("expected " + expected + ", got " + actual);
                } catch (RuntimeException e) {
                    if (baseline) throw new AssertionError("Invalid generator input " + source, e);
                    if (++failures <= 12)
                        System.err.println("DIFF " + row[0] + " " + row[1] + " " + e.getMessage()
                            + "\n" + original + "=> " + source + (code.equals(source) ? "" : "=> " + code));
                }
            }
        }
        System.out.printf("Generated programs: %d, comparisons: %d/%d%n", programs, compared-failures, compared);
        int seeded = 640, closures = 12;
        if (programs != seeded + closures || compared != seeded * 5 + closures * 2 || failures > 0) throw new AssertionError("Generated translations differ");
    }
}
