package dev.luancher.mod;

import com.google.gson.JsonParser;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.OptionalInt;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Compare the release Lua API and the checkout, keeping the native game and network entirely in memory. */
public final class Compatibility {
    private static final String RELEASE = "2137c5b";
    private static final String ENGINE = "lua-mod/src/main/resources/assets/luancher/lua/";
    private static final String RESOURCES = "launcher-app/resources/";
    private static final Path TESTS = Path.of("tools/tests");
    private static int failures;

    private static Map<String,String> release() throws Exception {
        Path archive = Path.of(System.getProperty("luancher.release", "lua-mod/build/packet-tests/0.6.0.zip"));
        Map<String,String> files = new LinkedHashMap<>();
        try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String path = entry.getName();
                if (path.endsWith(".lua") || path.endsWith("imports.json")) files.put(path, new String(zip.readAllBytes(), UTF_8));
            }
        }
        if (!files.containsKey(ENGINE + "prelude.lua"))
            throw new IllegalStateException("Local Git history must include the 0.6.0 release " + RELEASE);
        return files;
    }

    // Replace a directory completely so a removed file cannot silently fall back to the release.
    private static Map<String,String> checkout(Map<String,String> base, String directory) throws Exception {
        var result = new LinkedHashMap<>(base);
        result.keySet().removeIf(path -> path.startsWith(directory) && path.endsWith(".lua"));
        Path root = Path.of(directory);
        try (var stream = Files.walk(root)) {
            for (var file : stream.filter(f -> f.toString().endsWith(".lua")).toList()) {
                result.put(directory + root.relativize(file).toString().replace('\\', '/'), Files.readString(file));
            }
        }
        return result;
    }

    private static String host() throws Exception {
        String setup = Files.readString(TESTS.resolve("lua/lifecycle.lua"));
        return """
            local files = RELEASE_FILES
            RELEASE_FILES = nil
            local io = {open=function(path)
                local text = assert(files[path], "Missing offline fixture: "..path)
                return {read=function() return text end, close=function() end}
            end}
            """ + Files.readString(TESTS.resolve("lua/mock.lua")) + "\n"
            + Files.readString(TESTS.resolve("lua/widgets.lua")) + "\n"
            + setup.substring(0, setup.indexOf("if OFFLINE_OWNER then")) + "\n"
            + Files.readString(TESTS.resolve("compat/host.lua"));
    }

    private static String run(String host, Map<String,String> sources, String phase, String name,
                              String program, boolean legacy) {
        return run(host, sources, phase, name, program, legacy, null);
    }

    private static String run(String host, Map<String,String> sources, String phase, String name,
                              String program, boolean legacy, SandboxFixture fixture) {
        try (var lua = new Lua51()) {
            lua.openLibraries();
            lua.newTable();
            for (var file : sources.entrySet()) {
                lua.push(file.getValue());
                lua.setField(-2, file.getKey());
            }
            lua.setGlobal("RELEASE_FILES");
            if (name.startsWith("native:")) installPackets(lua, legacy, name);
            if (fixture != null) installNatives(lua, null, fixture.natives());
            lua.push(phase);
            lua.setGlobal("VARIANT");
            lua.push(legacy);
            lua.setGlobal("LEGACY");
            lua.push(name);
            lua.setGlobal("TEST_NAME");
            lua.push(program);
            lua.setGlobal("TEST_CODE");
            lua.run(host);
            lua.getGlobal("RESULT");
            return lua.toString(-1);
        } catch (Exception ex) {
            failures++;
            System.err.println("FAIL " + (legacy ? RELEASE : "checkout") + " " + name + " " + phase + ": " + ex);
            return "<error>";
        }
    }

    private static void installPackets(Lua51 lua, boolean legacy, String name) {
        var owner = new LuaScript("compat", null, true);
        var natives = new LinkedHashMap<String,LuaApi.Native>();
        if (legacy) ReleasePacketSpy.register(natives);
        else PacketSpy.register(natives);
        var packet = switch (name) {
            case "native:large list" -> new ClientboundRemoveEntitiesPacket(
                java.util.stream.IntStream.rangeClosed(1, 600).toArray());
            case "native:array" -> new ClientboundRemoveEntitiesPacket(
                java.util.stream.IntStream.rangeClosed(1, 96).toArray());
            case "native:bundle" -> new ClientboundBundlePacket(List.of(PacketChecks.HEALTH));
            case "native:optional" -> {
                var opt = EntityDataSerializer.forValueType(ByteBufCodecs.OPTIONAL_VAR_INT);
                yield new ClientboundSetEntityDataPacket(7, List.of(new DataValue<>(14, opt, OptionalInt.empty()),
                    new DataValue<>(15, opt, OptionalInt.of(9))));
            }
            case "native:mask" -> {
                var mask = new BitSet();
                mask.set(0);
                ClientboundLevelChunkPacketData data = PacketSpy.rebuild(null, ClientboundLevelChunkPacketData.class,
                    Map.of("buffer", List.of(1), "heightmaps", Map.of(), "blockEntitiesData", List.of()));
                var light = new ClientboundLightUpdatePacketData(mask, new BitSet(), new BitSet(), new BitSet(),
                    List.of(new byte[2048]), List.of());
                yield new ClientboundLevelChunkWithLightPacket(0, 0, data, light);
            }
            default -> PacketChecks.HEALTH;
        };
        long id = legacy ? ReleasePacketSpy.keep(packet, false) : PacketSpy.keep(packet, false, owner, 0, 0);
        lua.push(id);
        lua.setGlobal("FIXTURE");
        natives.keySet().retainAll(List.of("spyInfo", "spyModify", "spyCreate", "spyFields", "spyFieldTypes", "spyClear"));
        installNatives(lua, owner, natives);
    }

    private static void installNatives(Lua51 lua, LuaScript owner, Map<String,LuaApi.Native> natives) {
        lua.newTable();
        for (String key : natives.keySet()) {
            lua.push((party.iroiro.luajava.JFunction) state -> {
                try {
                    Object[] values = natives.get(key).call(owner, state);
                    state.push(true);
                    for (Object value : values) LuaApi.pushValue(state, value);
                    return values.length + 1;
                } catch (Exception ex) {
                    state.push(false);
                    state.push(ex.toString());
                    return 2;
                }
            });
            lua.setField(-2, key);
        }
        lua.setGlobal("TEST_NATIVES");
    }

    private static void smallScreen(String host, Map<String,String> installed) throws Exception {
        Path dir = Path.of(RESOURCES + "scripts/");
        int total = 0;
        try (var scripts = Files.list(dir)) {
            for (var file : scripts.filter(f -> f.toString().endsWith(".lua")).sorted().toList()) {
                run(host, installed, "small", "scripts/" + file.getFileName(), Files.readString(file), false);
                total++;
            }
        }
        var examples = JsonParser.parseString(Files.readString(Path.of(RESOURCES + "imports/imports.json"))).getAsJsonArray();
        for (var value : examples) {
            var row = value.getAsJsonObject();
            run(host, installed, "small", "imports/" + row.get("file").getAsString(), row.get("example").getAsString(), false);
        }
        System.out.printf("320x240 layouts: %d current scripts, %d library examples%n", total, examples.size());
    }

    public static void main(String[] args) throws Exception {
        String host = host();
        var old = release();
        var now = checkout(old, ENGINE);
        try (var fixture = new SandboxFixture()) {
            String result = run(host, now, "probe", "script boundaries",
                Files.readString(TESTS.resolve("compat/boundaries.lua")), false, fixture);
            if (!"ok".equals(result)) failures++;
            else System.out.println("PASS script boundaries: workspace, modules, HTTP and bridge (offline)");
        }
        var installed = checkout(now, RESOURCES + "imports/");
        // Scripts which hook packets need the list of packet names.
        installed.put("tools/packet-names.txt", Files.readString(Path.of("tools/packet-names.txt")));
        smallScreen(host, installed);
        var cases = JsonParser.parseString(Files.readString(TESTS.resolve("compat/cases.json"))).getAsJsonArray();
        for (var test : cases) {
            var fields = test.getAsJsonObject();
            String name = fields.get("name").getAsString();
            String source = fields.get("script").getAsString();
            String before = run(host, old, "probe", name, source, true);
            String after = run(host, now, "probe", name, source, false);
            String expected = fields.get("release").getAsString();
            String target = fields.has("current") ? fields.get("current").getAsString() : expected;
            if (!expected.equals(before) || !target.equals(after)) {
                System.err.printf("FAIL %s: expected %s -> %s%n", name, expected, target);
                failures++;
            }
            if (source.contains("require(")) {
                String upgraded = run(host, installed, "probe", name, source, false);
                String wanted = fields.has("installed") ? fields.get("installed").getAsString() : target;
                if (!wanted.equals(upgraded)) {
                    System.err.printf("FAIL installed %s: expected %s, got %s%n", name, wanted, upgraded);
                    failures++;
                }
                System.out.printf("INSTALLED %s: %s%n", name, upgraded);
            }
            System.out.printf("CHECK %s: %s -> %s%n", name, before, after);
        }
        Map<String,String> programs = new LinkedHashMap<>();
        old.forEach((path, source) -> {
            if (path.startsWith(RESOURCES + "scripts/") && path.endsWith(".lua"))
                programs.put(path.substring(RESOURCES.length()), source);
        });
        int scripts = programs.size();
        var examples = JsonParser.parseString(old.get(RESOURCES + "imports/imports.json")).getAsJsonArray();
        for (var value : examples) {
            var row = value.getAsJsonObject();
            programs.put("imports/" + row.get("file").getAsString(), row.get("example").getAsString());
        }
        if (scripts != 22 || programs.size() != 36) throw new AssertionError("Unexpected release inventory");
        for (var program : programs.entrySet()) {
            String name = program.getKey();
            String before = run(host, old, "world", name, program.getValue(), true);
            String after = run(host, now, "world", name, program.getValue(), false);
            // The new Lua scheduler counts an active bind as busy, including bind-only programs.
            String expected = switch (name) {
                case "scripts/blocks.lua", "scripts/ghost_shop.lua", "scripts/trade.lua",
                     "scripts/vein_miner.lua", "imports/macro.lua" -> before.replace("/false/false/", "/false/true/");
                default -> before;
            };
            if (!expected.equals(after)) {
                System.err.printf("FAIL resource state %s: expected %s, got %s%n", name, expected, after);
                failures++;
            }
            System.out.printf("RESOURCE %s: %s -> %s%n", name, before, after);
        }
        if (failures != 0) throw new AssertionError("Compatibility failures: " + failures);
        System.out.printf("PASS 0.6.0: %d probes, %d scripts, %d library examples%n", cases.size(), scripts, examples.size());
    }
}
