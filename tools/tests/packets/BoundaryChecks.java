package dev.luancher.mod;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.luancher.mod.PacketChecks.check;
import static java.nio.charset.StandardCharsets.UTF_8;

/** In-memory HTTP requests and disposable files under the packetTest build directory. */
final class BoundaryChecks {
    private static final String HOST = "Host: 127.0.0.1:32123\r\n";
    private static final String KEY = "X-Luancher-Token: test-token\r\n";
    private static final String START = "GET /status HTTP/1.1\r\n";
    private static final String REQUEST = START + HOST + KEY;

    private static BridgeRequest parse(String wire) throws IOException {
        return BridgeRequest.read(new ByteArrayInputStream(wire.getBytes(UTF_8)), 32123, "test-token");
    }

    private static void reject(int status, String wire) throws IOException {
        try { parse(wire); }
        catch (BridgeRequest.Rejected e) {
            check(e.status == status, "Expected HTTP " + status + ", got " + e.status + " " + e.getMessage());
            return;
        }
        throw new AssertionError("Unexpected bridge request acceptance");
    }

    private static void http() throws Exception {
        check(parse("") == null, "empty stream");
        check(parse(REQUEST + "\r\n").equals(new BridgeRequest("GET", "/status", "", "")), "extension status");
        String body = "{\"code\":\"print('€')\"}";
        String headers = (KEY + HOST + "Content-Type: application/json\r\nContent-Length: " + body.getBytes(UTF_8).length)
            .toLowerCase(Locale.ROOT);
        check(parse("POST /eval HTTP/1.1\r\n" + headers + "\r\n\r\n" + body).body().equals(body), "launcher JSON");
        check(parse("GET /logs?since=23 HTTP/1.1\r\n" + HOST + KEY + "Content-Length: 0\r\n\r\n").query()
            .equals("since=23"), "log cursor");
        reject(403, START + KEY + "\r\n");
        reject(403, REQUEST.replace("32123", "32122") + "\r\n");
        reject(403, REQUEST.replace("127.0.0.1", "example.invalid") + "\r\n");
        reject(403, REQUEST + "oRiGin: null\r\n\r\n");
        reject(403, REQUEST + "Origin:\r\n\r\n");
        reject(403, REQUEST.replace("GET", "OPTIONS") + "Origin: http://localhost\r\n\r\n");
        reject(405, REQUEST.replace("GET", "PUT") + "\r\n");
        reject(401, START + HOST + "\r\n");
        reject(401, REQUEST.replace("test-token", "wrong") + "\r\n");
        for (String line : new String[]{KEY.toLowerCase(Locale.ROOT), HOST, "Transfer-Encoding: chunked\r\n",
                "Content-Length: 0\r\nContent-Length: 0\r\n", "Content-Length: -1\r\n", "Content-Length: 1\r\n",
                " Origin: null\r\n", "X: " + "x".repeat(8192) + "\r\n", ("X: " + "x".repeat(4096) + "\r\n").repeat(8)})
            reject(400, REQUEST + line + "\r\n");
        reject(413, REQUEST + "Content-Length: 4194305\r\n\r\n");
        reject(400, REQUEST + "Content-Length: 1\r\n\r\né");
        reject(400, REQUEST);
        reject(400, REQUEST.replace("\r\n", "\n") + "\n");
        reject(400, REQUEST.replace("/status", "http://localhost/status") + "\r\n");
        var send = Bridge.class.getDeclaredMethod("sendRaw", OutputStream.class, int.class, String.class, String.class);
        send.setAccessible(true);
        var out = new ByteArrayOutputStream();
        send.invoke(null, out, 200, "text/plain", "€");
        String response = out.toString(UTF_8).toLowerCase(Locale.ROOT);
        check(!response.contains("access-control-") && response.contains("content-length: 3\r\n"), "response headers");
    }

    private static String request(String method, String path, String body, int expected) throws IOException {
        var response = new ByteArrayOutputStream();
        String wire = method + " " + path + " HTTP/1.1\r\n" + HOST + KEY
            + (body.isEmpty() ? "" : "Content-Length: " + body.getBytes(UTF_8).length + "\r\n") + "\r\n" + body;
        Bridge.handle(new ByteArrayInputStream(wire.getBytes(UTF_8)), response, 32123, "test-token");
        String text = response.toString(UTF_8);
        int start = text.indexOf("\r\n\r\n");
        check(text.startsWith("HTTP/1.1 " + expected + " ") && start >= 0, "Unexpected bridge response: " + text);
        return text.substring(start + 4);
    }

    @SuppressWarnings("unchecked")
    private static void scriptList() throws Exception {
        var lastField = ScriptManager.class.getDeclaredField("LAST");
        var activeField = ScriptManager.class.getDeclaredField("EXECUTIONS");
        lastField.setAccessible(true);
        activeField.setAccessible(true);
        var last = (Map<String, LuaScript>) lastField.get(null);
        var active = (List<LuaScript>) activeField.get(null);
        check(last.isEmpty() && active.isEmpty(), "expected isolated script list");
        var names = new ArrayList<String>();
        try {
            String name = "例/Łódź 🧰.lua";
            String heading = name + ":42: błąd ";
            String prefix = heading + "a".repeat(254 - heading.length());
            String message = prefix + "😀" + "\nframe: 警告".repeat(900) + "\nEND";
            var older = new LuaScript(name, null, false);
            PacketChecks.set(older, "status", LuaScript.Status.RUNNING);
            active.add(older);
            var main = new LuaScript(name, null, false);
            PacketChecks.set(main, "status", LuaScript.Status.ERROR);
            main.reported(message, true, false);
            names.add(name);
            last.put(name, main);
            String callback = "例.lua:7: zażółć 😀";
            var listener = new LuaScript("例.lua", null, false);
            PacketChecks.set(listener, "status", LuaScript.Status.RUNNING);
            active.add(listener);
            listener.reported(callback, false, false);
            listener.reported(callback, false, false);
            last.put(listener.name, listener);
            names.add(listener.name);
            names.add("unused.lua");
            names.add("finished.lua");
            last.put("finished.lua", new LuaScript("finished.lua", null, false));
            // Share one immutable 64 KiB value, including characters Gson escapes as six bytes.
            String large = "<".repeat(65536);
            for (int i = names.size(); i < 500; i++) {
                String file = "folder/Łódź " + i + ".lua";
                var sc = new LuaScript(file, null, false);
                PacketChecks.set(sc, "lastError", large);
                PacketChecks.set(sc, "errorKind", LuaScript.ErrorKind.LOG);
                PacketChecks.set(sc, "errorCount", 1L);
                names.add(file);
                last.put(file, sc);
            }
            var output = new ByteArrayOutputStream();
            // menuChecks covers the route and game thread. Here the 500 names replace disk I/O.
            Bridge.send(output, 200, Bridge.scriptList(names));
            String response = output.toString(UTF_8);
            int start = response.indexOf("\r\n\r\n") + 4;
            int bytes = output.size() - start;
            check(response.startsWith("HTTP/1.1 200 ") && start >= 4 && bytes < 1024 * 1024
                && response.substring(0, start).contains("Content-Length: " + bytes + "\r\n"), "GET /scripts size or UTF-8 length");
            var list = com.google.gson.JsonParser.parseString(response.substring(start)).getAsJsonArray();
            check(list.size() == 500, "missing scripts");
            var row = list.get(0).getAsJsonObject();
            check(row.get("name").getAsString().equals(name) && row.get("running").getAsBoolean()
                && row.get("executions").getAsInt() == 1 && row.get("lastExecution").getAsInt() == main.execution
                && row.get("lastStatus").getAsString().equals("error") && row.get("errorKind").getAsString().equals("main")
                && row.get("errorLine").getAsInt() == 42 && row.get("errorCount").getAsLong() == 1
                && row.get("lastError").getAsString().equals(prefix + "…"), "latest error or split Unicode code point");
            var cb = list.get(1).getAsJsonObject();
            check(cb.get("errorCount").getAsLong() == 2 && cb.get("errorLine").getAsInt() == 7
                && cb.get("lastError").getAsString().equals(callback) && cb.get("lastStatus").getAsString().equals("running")
                && cb.get("errorKind").getAsString().equals("callback"), "callback status");
            check(list.get(2).getAsJsonObject().size() == 3 && !list.get(3).getAsJsonObject().has("lastError")
                && !list.get(499).getAsJsonObject().has("errorLine"), "invented error details");
            String full = LuaLog.snapshot().stream().filter(e -> e.source().equals(name)).map(LuaLog.Entry::text)
                .collect(java.util.stream.Collectors.joining("\n"));
            check(message.equals(full) && message.equals(main.lastError()) && last.get(names.getLast()).lastError().equals(large),
                "script listing truncated the original");
            System.out.println("PASS GET /scripts 500 entries, " + bytes + " bytes, full Unicode traceback and repeat count");
        } finally {
            last.clear();
            active.clear();
            LuaLog.clear();
        }
    }

    private static void post(String path, String body, int expected, String message) throws IOException {
        String text = request("POST", path, body, expected);
        check(text.contains(message) && (expected == 200 || text.contains("\"error\":\"")), "Unexpected JSON: " + text);
    }

    private static void diagnosticsProbe(boolean paused) throws IOException {
        // The launcher currently checks both status and the complete error message before /execute.
        String body = request("POST", "/debug/profile", "{}", 400);
        check(body.equals("{\"error\":\"Expected a string in name\"}"), "profile probe: " + body);
        var state = com.google.gson.JsonParser.parseString(request("GET", "/debug/state", "", 200)).getAsJsonObject();
        check(state.get("paused").getAsBoolean() == paused, "debugger pause state changed");
        if (paused) check(state.get("line").getAsInt() == 3, "missing pause details");
        var features = state.getAsJsonArray("features");
        for (String feature : new String[]{"profile", "conditions"})
            check(features.contains(new com.google.gson.JsonPrimitive(feature)), "missing debugger feature " + feature);
        check(!Debugger.state().containsKey("features"), "request mutated the shared debugger state");
    }

    private static void clients() throws IOException {
        var requests = Files.readAllLines(Path.of(System.getProperty("luancher.test.requests")), UTF_8);
        var routes = new java.util.HashSet<String>();
        boolean conditional = false, profiled = false, probe = false;
        for (String encoded : requests) {
            var wire = java.util.Base64.getDecoder().decode(encoded);
            var request = BridgeRequest.read(new ByteArrayInputStream(wire), 32123, "test-token");
            try {
                var data = request.payload();
                if (routes.add(request.method() + " " + request.path())) {
                    // Simulate a client adding an unrecognised field to an otherwise working request.
                    var extra = data.deepCopy();
                    extra.addProperty("futureField", true);
                    try {
                        new BridgeRequest(request.method(), request.path(), request.query(), extra.toString()).payload();
                        throw new AssertionError(request.path() + " silently accepted futureField");
                    } catch (IllegalArgumentException rejection) {
                        check(rejection.getMessage().contains("futureField"), "wrong rejection: " + rejection);
                    }
                }
                switch (request.path()) {
                    case "/execute" -> {
                        check(data.has("name"), "missing script name");
                        profiled |= data.has("profile") && data.get("profile").getAsBoolean();
                    }
                    case "/eval" -> check(data.has("code"), "empty eval request");
                    case "/debug/profile" -> {
                        if (data.isEmpty()) probe = true;
                        else check(data.has("name") && data.has("execution"), "incomplete profile request");
                    }
                    case "/debug/breakpoints" -> {
                        check(data.has("name") && data.has("lines"), "missing breakpoints");
                        for (var entry : data.getAsJsonArray("lines")) {
                            if (entry.isJsonObject() && entry.getAsJsonObject().has("condition")) conditional = true;
                        }
                    }
                    case "/debug/command" -> check(data.has("command"), "missing command");
                }
            } catch (RuntimeException e) {
                throw new AssertionError(request.path() + " rejected " + request.body(), e);
            }
        }
        check(conditional && profiled && probe && routes.equals(java.util.Set.of("GET /status", "GET /scripts",
            "GET /logs", "GET /debug/state", "POST /eval", "POST /execute", "POST /debug/profile", "POST /reset",
            "POST /debug/breakpoints", "POST /debug/command", "POST /debug/clear")), "bridge client coverage: " + routes);
        System.out.println("PASS " + requests.size() + " launcher and VS Code requests across " + routes.size() + " routes");
    }

    private static void debugger() throws Exception {
        String bp = "/debug/breakpoints", profile = "/debug/profile";
        String name = "{\"name\":\"Światy\\\\Tęcza #2 [a] + '🙂.MLUA\"";
        String points = name + ",\"lines\":";
        String id = name + ",\"execution\":";
        var data = new BridgeRequest("POST", profile, "", id + "42}").payload();
        check(data.get("name").getAsString().equals("Światy/Tęcza #2 [a] + '🙂.MLUA")
            && data.get("execution").getAsInt() == 42, "profile name and id");
        check(!new BridgeRequest("POST", profile, "", name + "}").payload().has("execution"), "latest execution");
        check(new BridgeRequest("POST", "/run", "", name + ",\"profile\":true}").payload()
            .get("profile").getAsBoolean(), "start profiling");
        post(bp, points + "[2,{\"line\":3,\"condition\":\"score >= 7\"}]}", 200, "\"count\":2");
        String batch = java.util.stream.IntStream.rangeClosed(1, 1024).mapToObj(Integer::toString)
            .collect(java.util.stream.Collectors.joining(","));
        post(bp, points + "[" + batch + "]}", 200, "\"count\":1024");
        int version = Debugger.VERSION.get();
        post(bp, points + "[" + batch + ",1025]}", 400, "1024");
        post(bp, name + "}", 400, "lines");
        post(bp, points + "[1,2],\"lines\":[]}", 400, "Duplicate");
        post(bp, points + "[1,{}]}", 400, "line");
        post(bp, points + "[{\"line\":2,\"conditon\":\"n\"}]}", 400, "conditon");
        post(bp, points + "[{\"line\":2,\"condition\":\"run()\"}]}", 400, "comparison");
        post(bp, points + "[{\"line\":2,\"condition\":\"" + " ".repeat(257) + "\"}]}", 400, "256");
        post(bp, points + "[" + "1,".repeat(200000) + "1]}", 400, "1024");
        post(bp, points + "[".repeat(10000) + "]".repeat(10000) + "}", 400, "lines");
        post(bp, points + "[]", 400, "JSON");
        post(bp, points + "[]}{}", 400, "JSON");
        for (String value : new String[]{"null", "true", "{}", "\"1\"", "1"}) post(bp, points + value + "}", 400, "lines");
        for (String value : new String[]{"null", "false", "{}", "[1]", "1", "\"../a.lua\"", "\"a\\u0000.lua\"",
                "\"a//b.lua\"", "\"C:/tmp.lua\"", "\"a.\"", "\"\\ud800.lua\"", "\"" + "a".repeat(2049) + ".lua\""})
            post(profile, "{\"name\":" + value + "}", 400, "name");
        for (String value : new String[]{"null", "false", "{}", "[1]", "\"1\"", "0", "-1", "3.5", "1e2", "2147483648"}) {
            post(profile, id + value + "}", 400, "execution");
            post(bp, points + "[{\"line\":" + value + "}]}", 400, "line");
        }
        for (String value : new String[]{"null", "false", "{}", "[1]", "1"})
            post(bp, points + "[{\"line\":2,\"condition\":" + value + "}]}", 400, "condition");
        post(profile, "{\"execution\":42}", 400, "Expected a string in name");
        post(profile, id + "42,\"execution\":43}", 400, "Duplicate");
        diagnosticsProbe(false);
        post("/execute", name + ",\"profile\":\"true\"}", 400, "profile");
        post("/debug/command", "{\"command\":\"pause\"}", 400, "continue");
        post("/eval", "{}", 400, "code");
        var paused = Debugger.class.getDeclaredField("paused");
        paused.setAccessible(true);
        paused.set(null, java.util.Map.of("paused", true, "line", 3));
        try {
            diagnosticsProbe(true);
            post(profile, name + "}", 400, "Resume");
        } finally { paused.set(null, null); }
        check(Debugger.VERSION.get() == version, "invalid requests changed breakpoints");
        post(bp, points + "[]}", 200, "\"count\":0");
        System.out.println("PASS in-memory profile probe, features, conditional breakpoints and HTTP 400 responses");
    }

    private interface Action { void run() throws IOException; }

    private static void refused(Action action) throws IOException {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Expected workspace rejection");
    }

    private static void deniedLink(Action action) throws IOException {
        try { action.run(); }
        catch (IOException e) {
            check(e.getMessage().contains("Links and special files"), "unclear link error: " + e);
            return;
        }
        throw new AssertionError("Unexpected access to link");
    }

    private static void deniedModule(Path scripts, String name) {
        try { NetApi.readModule(scripts, name, 1024); }
        catch (IllegalStateException e) {
            check(e.getMessage().contains("Unsafe script path or link"), "unclear module link error");
            return;
        }
        throw new AssertionError("Expected module link rejection");
    }

    private static void linkChecks(FilesApi.Workspace ws, String link) throws IOException {
        deniedLink(() -> ws.read(link));
        deniedLink(() -> ws.save(link, "bad", false));
        deniedLink(() -> ws.save(link, "bad", true));
        deniedLink(() -> ws.move(link, "moved"));
        deniedLink(() -> ws.move("safe", link));
        deniedLink(() -> ws.delete(link));
        check(ws.read("safe").equals("keep"), "failed move lost the source");
    }

    private static void workspace() throws Exception {
        Path dir = Files.createTempDirectory("workspace-");
        for (int i = 0; i < 16; i++) check(FilesApi.cloudTag(0x9000001A | (i << 12)), "cloud tag");
        for (int tag : new int[]{0, 0xA0000003, 0xA000000C, 0x9000001B})
            check(!FilesApi.cloudTag(tag), "unexpected Windows tag");
        if (java.io.File.separatorChar == '\\') {
            Path drive = Path.of("D:/OneDrive - Test/Światy gracza/scripts/workspace");
            check(new FilesApi.Workspace(drive).lexical("Dane/Łódź 1.txt").equals(drive.resolve("dane/ŁÓDŹ 1.TXT")),
                "alternate Windows volume or case");
        }
        Path game = Files.createDirectory(dir.resolve("OneDrive - Światy gracza"));
        Path root = game.resolve("scripts/workspace");
        var ws = new FilesApi.Workspace(root);
        ws.save("Żółć i spółka/Łódź 1.txt", "Zażółć", false);
        String readName = Files.exists(root.resolve("żółć i spółka/ŁÓDŹ 1.TXT"))
            ? "żółć i spółka/ŁÓDŹ 1.TXT" : "Żółć i spółka/Łódź 1.txt";
        check(ws.read(readName).equals("Zażółć"), "spaces, case and accents");
        ws.move(readName, "Żółć i spółka/plik 2.txt");
        check(ws.list("Żółć i spółka", false).getFirst().get("name").equals("plik 2.txt"), "Unicode move");
        ws.delete("Żółć i spółka");
        ws.mkdir("records");
        ws.save("/records/a", "\ufeff€", false);
        ws.save("records\\a", "!", true);
        check(ws.read("records/a").equals("€!") && ws.read("missing") == null, "UTF-8 BOM or missing");
        ws.move("records/a", "saved/b");
        ws.save("records/c", "new", false);
        ws.move("records/c", "saved/b");
        check(ws.read("saved/b").equals("new") && ws.list("", false).size() == 2 && ws.list("", true).size() == 3,
            "move, replace or recursive list");
        Files.write(root.resolve("malformed"), new byte[]{(byte) 0xff});
        refused(() -> ws.read("malformed"));
        ws.delete("malformed");
        ws.save("safe", "keep", false);
        for (var bad : new String[]{"../outside", "a/../../outside", "//host/path", "C:/file", "safe:other", "NUL.txt"}) {
            refused(() -> ws.save(bad, "bad", false));
            refused(() -> ws.move("safe", bad));
            refused(() -> ws.move(bad, "safe"));
        }
        refused(() -> ws.delete("."));
        refused(() -> ws.move("", "new"));
        refused(() -> ws.move("safe", "records/.."));
        refused(() -> ws.move("records", "records/sub"));
        Path original = Files.writeString(dir.resolve("untouched"), "original");
        Path link = Files.createLink(root.resolve("records/alias"), original);
        linkChecks(ws, "records/alias");
        ws.save("records/sibling", "intact", false);
        var rows = ws.list("records", false);
        check(rows.size() == 1 && rows.getFirst().get("path").equals("records/sibling"), "list skipped safe siblings");
        check(ws.list("", true).size() == 5, "recursive list should hide only the hard link");
        refused(() -> ws.move("records", "moved"));
        refused(() -> ws.delete("records"));
        check(ws.read("records/sibling").equals("intact"), "partial delete before link rejection");
        Files.delete(link);
        boolean symbolic = true;
        try { Files.createSymbolicLink(link, original); }
        catch (IOException unavailable) { symbolic = false; }
        if (symbolic) {
            linkChecks(ws, "records/alias");
            Files.delete(link);
            Files.createSymbolicLink(link, dir);
            linkChecks(ws, "records/alias/untouched");
            deniedModule(root.getParent(), "workspace.records.alias.untouched");
            refused(() -> ws.mkdir("records/alias/new"));
            Files.delete(link);
        }
        check(Files.readString(original).equals("original"), "external file modified");
        check(ws.delete("saved") && !ws.delete("saved"), "recursive delete");
        ws.delete("safe");
        ws.delete("records");
        Files.delete(original);
        Files.delete(root);
        Files.delete(root.getParent());
        Files.delete(game);
        Files.delete(dir);
        System.out.println("PASS bridge and workspace (hard links, symbolic links: " + (symbolic ? "tested" : "unavailable") + ")");
    }

    static void run() throws Exception {
        http();
        clients();
        debugger();
        scriptList();
        workspace();
        // Optional NTFS junction fixture under packetTest's private temp directory.
        Path fixture = Path.of(System.getProperty("java.io.tmpdir"), "junction-checks");
        if (Files.isDirectory(fixture)) {
            var ws = new FilesApi.Workspace(fixture.resolve("scripts/workspace"));
            linkChecks(ws, "records/alias/untouched");
            deniedModule(fixture.resolve("scripts"), "workspace.records.alias.untouched");
            refused(() -> ws.mkdir("records/alias/new"));
            check(ws.list("records", false).isEmpty(), "junction listed");
            check(ws.list("", true).size() == 2, "junction traversal or missing sibling");
            deniedLink(() -> ws.list("records/alias", true));
            refused(() -> ws.move("records", "moved"));
            refused(() -> ws.delete("records"));
            refused(() -> new FilesApi.Workspace(fixture.resolve("scripts/workspace/records/alias")).resolve(""));
            check(Files.readString(fixture.resolve("target/untouched")).equals("original"), "junction target modified");
            System.out.println("PASS NTFS junction at workspace and intermediate directory");
        }
    }
}
