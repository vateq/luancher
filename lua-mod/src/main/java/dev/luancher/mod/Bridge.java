package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * GET  /scripts             [{name, running, executions, lastExecution?, lastStatus?,
 *                            errorKind?, lastError? (preview), errorCount?, errorLine? (1-based)}]
 * GET  /logs?since=N        {entries: [{seq, time, level, source, text}], next}
 * GET  /completions         completions.txt
 * POST /eval   {code}       runs Lua in the console state (like the F9 console)
 * POST /run    {name}       reads scripts/&lt;name&gt; from disk and runs it (a new execution; /execute is the same)
 * GET  /debug/state         {paused, features: ["profile", "conditions"], ...} (also available while paused)
 * POST /debug/profile {name, execution?} retrieves the latest or a specific execution's profile
 * POST /debug/breakpoints {name, lines} replaces up to 1024 lines (numbers or {line, condition?}). [] clears them.
 * POST /reset {name?}       ends the runs of one script, or all code without a name, and undoes their game changes
 *                           (/clear, /stop, /stopall are aliases)
 * </pre>
 */
final class Bridge {
    private Bridge() {}

    private static final int ERROR_PREVIEW = 256;
    private static final Gson GSON = new Gson();
    private static ServerSocket server;
    private static String token;
    private static final java.util.concurrent.Semaphore REQUESTS = new java.util.concurrent.Semaphore(24);

    static Path file() { return FabricLoader.getInstance().getGameDir().resolve("luancher-bridge.json"); }

    static Path ownFile() { return FabricLoader.getInstance().getGameDir().resolve("luancher-bridge-" + ProcessHandle.current().pid() + ".json"); }

    static void start() {
        try {
            byte[] b = new byte[24];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            token = sb.toString();
            server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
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
                if (!REQUESTS.tryAcquire()) { s.close(); continue; }
                Thread.ofVirtual().name("Luancher bridge request").start(() -> {
                    try { handle(s); } finally { REQUESTS.release(); }
                });
            } catch (IOException e) {
                return;
            }
        }
    }

    private static void handle(Socket s) {
        try (s) {
            s.setSoTimeout(10000);
            handle(new BufferedInputStream(s.getInputStream()), s.getOutputStream(), s.getLocalPort(), token);
        } catch (IOException ignored) { /* peer disconnected */ }
    }

    static void handle(InputStream in, OutputStream out, int port, String requestToken) throws IOException {
        BridgeRequest request;
        Object result;
        try {
            request = BridgeRequest.read(in, port, requestToken);
            if (request == null) return;
            result = route(request.method(), request.path(), request.query(), request.payload());
        } catch (BridgeRequest.Rejected e) {
            send(out, e.status, Map.of("error", e.getMessage()));
            return;
        } catch (Exception e) {
            Throwable cause = e instanceof java.util.concurrent.ExecutionException ? e.getCause() : e;
            boolean timeout = cause instanceof java.util.concurrent.TimeoutException;
            int status = timeout ? 504 : cause instanceof IllegalArgumentException ? 400 : 500;
            String message = timeout ? "The game did not answer in time" : String.valueOf(cause.getMessage());
            send(out, status, Map.of("error", message));
            return;
        }
        if (result instanceof String str && request.path().equals("/completions")) sendRaw(out, 200, "text/plain; charset=utf-8", str);
        else send(out, 200, result);
    }

    // The launcher polls the whole list. Bound each preview before serializing, even for
    // JSON-escaped text. Only the detached row changes. F9 and /logs retain the traceback.
    static List<Map<String, Object>> scriptList(List<String> names) {
        List<Map<String, Object>> rows = new ArrayList<>(names.size());
        for (String name : names) {
            var row = ScriptManager.scriptStatus(name);
            if (row.get("lastError") instanceof String text && text.length() > ERROR_PREVIEW) {
                int end = ERROR_PREVIEW - 1;
                if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
                row.put("lastError", text.substring(0, end) + "…");
            }
            rows.add(row);
        }
        return rows;
    }

    private static Object route(String method, String path, String query, JsonObject json) throws Exception {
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
                return scriptList(ScriptManager.files());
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
                if (!json.has("code")) throw new IllegalArgumentException("Missing code string");
                String code = json.get("code").getAsString();
                yield onMain(() -> {
                    LuaLog.add(LuaLog.Level.INPUT, "launcher", code.length() > 300 ? code.substring(0, 300) + "…" : code);
                    LuancherApi.chatRun = false;
                    ScriptManager.console().eval(code);
                    String error = ScriptManager.console().lastError();
                    return error == null ? Map.of("ok", true) : Map.of("ok", false, "error", error);
                });
            }
            case "POST /run", "POST /execute" -> {
                String name = requiredString(json, "name");
                boolean profile = json.has("profile") && json.get("profile").getAsBoolean();
                yield onMain(() -> {
                    ScriptManager.refresh();
                    if (!ScriptManager.files().contains(name)) return Map.of("ok", false, "error", "No script " + name);
                    LuaScript sc = ScriptManager.execute(name, profile);
                    if (sc.lastError() != null) return Map.of("ok", false, "running", false, "error", sc.lastError());
                    return Map.of("ok", true, "running", sc.isRunning(), "execution", sc.execution);
                });
            }
            case "POST /debug/profile" -> {
                // Older launchers probe with {} and match the exact missing-name error, even while paused.
                String name = requiredString(json, "name");
                if (Boolean.TRUE.equals(Debugger.state().get("paused")))
                    throw new IllegalArgumentException("Resume the paused script before requesting a profile");
                int id = json.has("execution") ? json.get("execution").getAsInt() : -1;
                yield onMain(() -> {
                    LuaScript sc = ScriptManager.last(name);
                    if (id >= 0 && (sc == null || sc.execution != id))
                        sc = ScriptManager.executions().stream().filter(s -> s.execution == id && s.name.equals(name)).findFirst().orElse(null);
                    if (sc == null) throw new IllegalArgumentException("No such execution for " + name);
                    return ScriptDiagnostics.snapshot(sc, sc.lua);
                });
            }
            case "POST /reset", "POST /clear", "POST /stopall", "POST /stop" -> {
                if (!json.has("name")) {
                    Debugger.command("stop");
                    yield onMain(() -> { ScriptManager.clear(); return Map.of("ok", true); });
                }
                String name = requiredString(json, "name");
                var state = Debugger.state(); // a paused script holds the game thread
                if (name.equals(state.get("script"))) Debugger.command("stop");
                else if (Boolean.TRUE.equals(state.get("paused")))
                    throw new IllegalArgumentException("Resume the paused script first: " + state.get("script"));
                yield onMain(() -> Map.of("ok", true, "stopped", ScriptManager.clear(name)));
            }
            // debugger: these run on the bridge thread, because a paused script holds the game thread
            case "POST /debug/breakpoints" -> {
                String name = requiredString(json, "name");
                if (!json.has("lines")) throw new IllegalArgumentException("Missing lines array. Use [] to clear breakpoints");
                int count = Debugger.configure(name, json.getAsJsonArray("lines"));
                yield Map.of("ok", true, "count", count);
            }
            case "POST /debug/clear" -> { Debugger.clearAll(); yield Map.of("ok", true); }
            case "GET /debug/state" -> {
                var state = new LinkedHashMap<>(Debugger.state());
                state.put("features", List.of("profile", "conditions"));
                yield state;
            }
            case "POST /debug/command" -> {
                String command = requiredString(json, "command");
                if (!command.equals("step") && !command.equals("stop") && !command.equals("continue"))
                    throw new IllegalArgumentException("Expected command: step, stop or continue");
                yield Map.of("ok", Debugger.command(command));
            }
            default -> Map.of("error", "unknown endpoint " + method + " " + path);
        };
    }

    private static String requiredString(JsonObject json, String key) {
        var value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank())
            throw new IllegalArgumentException("Expected a string in " + key);
        return value.getAsString();
    }

    private interface Task { Object run() throws Exception; }

    /** Runs on the client thread (scripts and the game are not thread-safe) and waits up to 5 s. */
    private static Object onMain(Task task) throws Exception {
        var queued = new java.util.concurrent.FutureTask<>(task::run);
        Minecraft.getInstance().execute(queued);
        try {
            return queued.get(5, TimeUnit.SECONDS);
        } finally {
            // A timed-out request must not execute later when a breakpoint is released.
            if (!queued.isDone()) queued.cancel(false);
        }
    }

    static void send(OutputStream out, int code, Object result) throws IOException {
        sendRaw(out, code, "application/json; charset=utf-8", GSON.toJson(result));
    }

    private static void sendRaw(OutputStream out, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : code == 204 ? "No Content" : "Error") + "\r\n"
            + "Content-Type: " + type + "\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
