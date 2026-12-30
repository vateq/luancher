package dev.luancher.mod;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Isolated game and launcher directories. No sockets, credentials or user files. */
final class SandboxFixture implements AutoCloseable {
    private final Path root, scripts, workspace, accounts, token, alias;
    private final FilesApi.Workspace files;
    private Object[] reply;

    SandboxFixture() throws IOException {
        root = Files.createTempDirectory("script-boundaries-");
        scripts = Files.createDirectory(root.resolve("scripts"));
        workspace = Files.createDirectory(scripts.resolve("workspace"));
        accounts = Files.writeString(root.resolve("accounts.json"), "return 91");
        token = Files.writeString(root.resolve("bridge.json"), "fixture");
        alias = Files.createLink(workspace.resolve("linked.lua"), accounts);
        files = new FilesApi.Workspace(workspace);
    }

    @FunctionalInterface
    private interface Operation { Object[] run(party.iroiro.luajava.Lua l) throws IOException; }

    private static LuaApi.Native checked(Operation operation) {
        return (sc, l) -> {
            try { return operation.run(l); }
            catch (IOException e) { throw new IllegalStateException(e.getMessage(), e); }
        };
    }

    Map<String,LuaApi.Native> natives() {
        return Map.of(
            "fileRead", checked(l -> of(files.read(str(l, 1)))),
            "fileWrite", checked(l -> { files.save(str(l, 1), str(l, 2), l.toBoolean(3)); return LuaApi.NONE; }),
            "readModule", (sc, l) -> NetApi.readModule(scripts, str(l, 1), 1024),
            "httpStart", checked(l -> {
                var req = NetApi.request(str(l, 1), l.isNoneOrNil(2) ? "GET" : str(l, 2), null, l.isNoneOrNil(4) ? null : str(l, 4));
                String host = req.uri().getRawAuthority();
                if (host.equals("127.0.0.1:32123")) {
                    StringBuilder wire = new StringBuilder(req.method() + " " + req.uri().getPath() + " HTTP/1.1\r\nHost: " + host + "\r\n");
                    req.headers().map().forEach((key, values) -> values.forEach(v -> wire.append(key).append(": ").append(v).append("\r\n")));
                    var out = new ByteArrayOutputStream();
                    Bridge.handle(new ByteArrayInputStream(wire.append("\r\n").toString().getBytes(UTF_8)), out, 32123, "fixture");
                    String text = out.toString(UTF_8);
                    reply = of(true, Integer.parseInt(text.split(" ")[1]), text.substring(text.indexOf("\r\n\r\n") + 4), Map.of(), 0);
                } else if (host.equals("192.168.1.2")) {
                    reply = of(true, 200, "local", Map.of(), 5);
                } else throw new AssertionError("Unexpected offline destination");
                return of(1);
            }),
            "httpPoll", (sc, l) -> reply);
    }

    @Override public void close() throws IOException {
        if (!Files.readString(accounts).equals("return 91") || !Files.readString(token).equals("fixture"))
            throw new AssertionError("Data outside workspace changed");
        Files.deleteIfExists(workspace.resolve("sample.lua"));
        Files.delete(alias);
        Files.delete(token);
        Files.delete(accounts);
        Files.delete(workspace);
        Files.delete(scripts);
        Files.delete(root);
    }
}
