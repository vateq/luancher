package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Local bridge between the game and the Luancher launcher / the VS Code extension.
 *
 * <p>A tiny HTTP server on 127.0.0.1 (random port). The port and a random token are written to
 * {@code <game dir>/luancher-bridge.json}; every request must send the token in the {@code X-Luancher-Token} header,
 * so web pages cannot talk to it. Nothing listens on the network.</p>
 *
 * <pre>
 * GET  /status              {inGame, player, minecraft, running: [...]}
 * GET  /scripts             [{name, running, executions}]
 * GET  /logs?since=N        {entries: [{seq, time, level, source, text}], next}
 * GET  /completions         completions.txt
 * POST /eval   {code}       runs Lua in the console state (like the F9 console)
 * POST /run    {name}       reads scripts/&lt;name&gt; from disk and runs it (a new execution; /execute is the same)
 * POST /reset               ends all running code and undoes its game changes (/clear, /stop, /stopall are aliases)
 * </pre>
 */
final class Bridge {
    private Bridge() {}

    private static final Gson GSON = new Gson();
    private static ServerSocket server;
    private static String token;

    static Path file() { return FabricLoader.getInstance().getGameDir().resolve("luancher-bridge.json"); }

    static Path ownFile() { return FabricLoader.getInstance().getGameDir().resolve("luancher-bridge-" + ProcessHandle.current().pid() + ".json"); }

    static void start() {
        try {
            byte[] b = new byte[24];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            token = sb.toString();
            server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("port", server.getLocalPort());
            info.put("token", token);
            info.put("pid", ProcessHandle.current().pid());
            try { info.put("player", net.minecraft.client.Minecraft.getInstance().getUser().getName()); } catch (Throwable ignored) {}
            String json = GSON.toJson(info);
            // luancher-bridge.json = the newest game; luancher-bridge-<pid>.json = this game (several games can share an instance)
            Files.writeString(file(), json, StandardCharsets.UTF_8);
            Files.writeString(ownFile(), json, StandardCharsets.UTF_8);
            // Files of games that were killed (no shutdown hook ran) are removed.
            try (var files = Files.list(FabricLoader.getInstance().getGameDir())) {
                files.forEach(f -> {
                    var m = java.util.regex.Pattern.compile("luancher-bridge-(\\d+)\\.json").matcher(f.getFileName().toString());
                    if (m.matches() && ProcessHandle.of(Long.parseLong(m.group(1))).map(ProcessHandle::isAlive).orElse(false) == false) {
                        try { Files.deleteIfExists(f); } catch (Exception ignored) {}
                    }
                });
            } catch (Exception ignored) {}
            Thread t = new Thread(Bridge::acceptLoop, "Luancher bridge");
            t.setDaemon(true);
            t.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    Files.deleteIfExists(ownFile());
                    String main = Files.exists(file()) ? Files.readString(file(), StandardCharsets.UTF_8) : "";
                    if (main.contains("\"pid\":" + ProcessHandle.current().pid() + ",") || main.contains("\"pid\":" + ProcessHandle.current().pid() + "}"))
                        Files.deleteIfExists(file());
                } catch (IOException ignored) {}
            }));
            LuaLog.info("Luancher", "Launcher bridge ready on 127.0.0.1:" + server.getLocalPort());
        } catch (Exception e) {
            LuaLog.warn("Luancher", "Launcher bridge could not start: " + e.getMessage());
        }
    }

    private static void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                Thread t = new Thread(() -> handle(s), "Luancher bridge request");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private static void handle(Socket s) {
        try (s) {
            s.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], target = parts[1];
            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) headers.put(line.substring(0, c).trim().toLowerCase(java.util.Locale.ROOT), line.substring(c + 1).trim());
            }
            int len = 0;
            try { len = Integer.parseInt(headers.getOrDefault("content-length", "0")); } catch (NumberFormatException ignored) {}
            if (len > 4 * 1024 * 1024) { send(s.getOutputStream(), 413, "{\"error\":\"too big\"}"); return; }
            byte[] body = in.readNBytes(len);
            OutputStream out = s.getOutputStream();
            if (method.equals("OPTIONS")) { send(out, 204, ""); return; }
            if (!token.equals(headers.get("x-luancher-token"))) { send(out, 401, "{\"error\":\"bad token\"}"); return; }
            String path = target, query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }
            Object result = route(method, path, query, new String(body, StandardCharsets.UTF_8));
            if (result instanceof String str && path.equals("/completions")) sendRaw(out, 200, "text/plain; charset=utf-8", str);
            else send(out, 200, GSON.toJson(result));
        } catch (Exception e) {
            try { send(s.getOutputStream(), 500, GSON.toJson(Map.of("error", String.valueOf(e.getMessage())))); } catch (Exception ignored) {}
        }
    }

    private static Object route(String method, String path, String query, String body) throws Exception {
        JsonObject json = body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();
        return switch (method + " " + path) {
            case "GET /status" -> onMain(() -> {
                Minecraft mc = Minecraft.getInstance();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("inGame", mc.level != null && mc.player != null);
                m.put("player", mc.getUser().getName());
                m.put("minecraft", net.minecraft.SharedConstants.getCurrentVersion().name());
                List<String> running = new ArrayList<>();
                for (LuaScript sc : ScriptManager.executions()) running.add(sc.name);
                m.put("running", running);
                return m;
            });
            case "GET /scripts" -> onMain(() -> {
                ScriptManager.refresh();
                List<Object> list = new ArrayList<>();
                for (String name : ScriptManager.files()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", name);
                    long n = ScriptManager.runningCount(name);
                    m.put("running", n > 0);
                    m.put("executions", n);
                    list.add(m);
                }
                return list;
            });
            case "GET /logs" -> {
                long since = 0;
                for (String kv : query.split("&")) if (kv.startsWith("since=")) since = Long.parseLong(kv.substring(6));
                List<Object> list = new ArrayList<>();
                long next = since;
                for (LuaLog.Entry e : LuaLog.since(since)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("seq", e.seq());
                    m.put("time", e.time());
                    m.put("level", e.level().name().toLowerCase(java.util.Locale.ROOT));
                    m.put("source", e.source());
                    m.put("text", e.text());
                    list.add(m);
                    next = Math.max(next, e.seq());
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("entries", list);
                m.put("next", next);
                yield m;
            }
            case "GET /completions" -> {
                try (InputStream in = Bridge.class.getResourceAsStream("/assets/luancher/lua/completions.txt")) {
                    yield in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            case "POST /eval" -> {
                String code = json.has("code") ? json.get("code").getAsString() : "";
                yield onMain(() -> {
                    LuaLog.add(LuaLog.Level.INPUT, "launcher", code.length() > 300 ? code.substring(0, 300) + "…" : code);
                    LuancherApi.chatRun = false;
                    ScriptManager.console().eval(code);
                    return Map.of("ok", true);
                });
            }
            case "POST /run", "POST /execute" -> {
                String name = json.get("name").getAsString();
                yield onMain(() -> {
                    ScriptManager.refresh();
                    if (!ScriptManager.files().contains(name)) return Map.of("ok", false, "error", "No script " + name);
                    LuaScript sc = ScriptManager.execute(name);
                    return Map.of("ok", sc != null, "running", sc != null && sc.isRunning());
                });
            }
            case "POST /reset", "POST /clear", "POST /stopall", "POST /stop" -> onMain(() -> { ScriptManager.reset(); return Map.of("ok", true); });
            // debugger: these run on the bridge thread, because a paused script holds the game thread
            case "POST /debug/breakpoints" -> {
                String name = json.get("name").getAsString();
                List<Integer> lines = new ArrayList<>();
                if (json.has("lines")) for (var e : json.getAsJsonArray("lines")) lines.add(e.getAsInt());
                Debugger.setBreakpoints(name, lines);
                yield Map.of("ok", true, "count", lines.size());
            }
            case "POST /debug/clear" -> { Debugger.clearAll(); yield Map.of("ok", true); }
            case "GET /debug/state" -> Debugger.state();
            case "POST /debug/command" -> Map.of("ok", Debugger.command(json.get("command").getAsString()));
            default -> Map.of("error", "unknown endpoint " + method + " " + path);
        };
    }

    private interface Task { Object run() throws Exception; }

    /** Runs on the client thread (scripts and the game are not thread-safe) and waits up to 5 s. */
    private static Object onMain(Task task) throws Exception {
        CompletableFuture<Object> f = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> {
            try { f.complete(task.run()); } catch (Throwable e) { f.completeExceptionally(e); }
        });
        return f.get(5, TimeUnit.SECONDS);
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("line too long");
        }
        return c == -1 && sb.isEmpty() ? null : sb.toString();
    }

    private static void send(OutputStream out, int code, String json) throws IOException {
        sendRaw(out, code, "application/json; charset=utf-8", json);
    }

    private static void sendRaw(OutputStream out, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : code == 204 ? "No Content" : "Error") + "\r\n"
            + "Content-Type: " + type + "\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n"
            + "Access-Control-Allow-Origin: null\r\nAccess-Control-Allow-Headers: X-Luancher-Token, Content-Type\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
