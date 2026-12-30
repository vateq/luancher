package dev.luancher.mod;

import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.world.effect.MobEffectInstance;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;
import static dev.luancher.mod.LuaApi.str;

/**
 * Cookie-free HttpService, connection diagnostics and EffectService natives.
 */
final class NetApi {
    private NetApi() {}

    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_PENDING = 16;
    private static final int MAX_REDIRECTS = 4;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    // No HTTP threads or selector during ordinary play without HTTP scripts.
    private static final class Client {
        static final HttpClient INSTANCE = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    record Body(String text, int length) {
        static Body decode(byte[] bytes, boolean binary) {
            return new Body(binary ? java.util.Base64.getEncoder().encodeToString(bytes)
                : new String(bytes, StandardCharsets.UTF_8), bytes.length);
        }
    }

    private record Pending(LuaScript owner, CompletableFuture<HttpResponse<Body>> future) {}

    private static final Map<Integer, Pending> PENDING = new ConcurrentHashMap<>();
    private static int nextId = 1;

    // One vanilla server-list query per script. Isolate blocking DNS and connection setup from the client tick.
    private static final Map<LuaScript, Query> QUERIES = new java.util.HashMap<>();

    private static final class Query {
        final ServerData data;
        final ServerStatusPinger pinger = new ServerStatusPinger();
        final long started = System.nanoTime();
        final CompletableFuture<Void> opening;
        volatile boolean received, closed;

        Query(String address) {
            data = new ServerData(address, address, ServerData.Type.OTHER);
            opening = CompletableFuture.runAsync(() -> {
                try {
                    if (closed) return;
                    pinger.pingServer(data, () -> {}, () -> received = true, EventLoopGroupHolder.remote(false));
                } catch (java.net.UnknownHostException ex) {
                    throw new java.util.concurrent.CompletionException(ex);
                }
            });
        }

        void close() {
            closed = true;
            // If DNS is still resolving, also close a channel created after Clear.
            opening.whenCompleteAsync((unused, failure) -> pinger.removeAll());
        }

        Map<String, Object> poll() {
            if (System.nanoTime() - started > 10_000_000_000L)
                return Map.of("Success", false, "Error", "Server status timed out");
            if (!opening.isDone()) return null;
            if (opening.isCompletedExceptionally()) return Map.of("Success", false, "Error", "Could not reach the server");
            pinger.tick();
            if (!received) {
                if (data.status == net.minecraft.network.chat.CommonComponents.EMPTY)
                    return Map.of("Success", false, "Error", "Could not reach the server");
                return null;
            }
            return Map.of("Success", true, "Ping", data.ping, "Protocol", data.protocol,
                "Version", data.version == null ? "" : data.version.getString(),
                "Motd", data.motd == null ? "" : data.motd.getString(2048),
                "Online", data.players == null ? -1 : data.players.online(),
                "MaxPlayers", data.players == null ? -1 : data.players.max());
        }
    }

    static boolean owns(LuaScript s) {
        for (var p : PENDING.values()) if (p.owner == s) return true;
        return false;
    }

    static void releaseOwnedBy(LuaScript s) {
        QUERIES.entrySet().removeIf(e -> {
            if (s != null && e.getKey() != s) return false;
            e.getValue().close();
            return true;
        });
        PENDING.entrySet().removeIf(e -> {
            if (s != null && e.getValue().owner != s) return false;
            e.getValue().future.cancel(true);
            return true;
        });
    }

    private static Map<String, Object> connectionInfo(net.minecraft.network.Connection connection) {
        var listener = connection == null ? null : connection.getPacketListener();
        boolean connected = connection != null && connection.isConnected();
        return Map.of("ConnectionId", Integer.toUnsignedLong(System.identityHashCode(connection)),
            "Connected", connected, "Memory", connected && connection.isMemoryConnection(),
            "Phase", listener == null ? "offline" : listener.protocol().id(),
            "Accepting", listener != null && listener.isAcceptingMessages(),
            "AverageReceived", connected ? connection.getAverageReceivedPackets() : 0f,
            "AverageSent", connected ? connection.getAverageSentPackets() : 0f);
    }

    private static boolean cookieHeader(String key) {
        return key.equalsIgnoreCase("cookie") || key.equalsIgnoreCase("cookie2")
            || key.equalsIgnoreCase("set-cookie") || key.equalsIgnoreCase("set-cookie2");
    }

    private static void validateUri(URI uri) {
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
            throw new IllegalArgumentException("Http: only http:// and https:// URLs");
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535)
            throw new IllegalArgumentException("Http: expected a host and valid port without embedded credentials");
    }

    // Kept independent of transport so validation never has to open a connection.
    static HttpRequest request(String url, String method, String body, String headers) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw new IllegalArgumentException("Http: invalid URL");
        }
        validateUri(uri);
        if (!java.util.Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD").contains(method))
            throw new IllegalArgumentException("Http: unknown method " + method);
        if (body != null && body.length() > MAX_BYTES) throw new IllegalArgumentException("Http: the body is larger than 8 MiB");
        byte[] data = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
        if (data != null && data.length > MAX_BYTES) throw new IllegalArgumentException("Http: the body is larger than 8 MiB");
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
            .header("User-Agent", "Luancher-Lua/1.0").header("Accept", "*/*");
        boolean hasType = false;
        if (headers != null) {
            if (headers.length() > 65536 || headers.getBytes(StandardCharsets.UTF_8).length > 65536)
                throw new IllegalArgumentException("Http: request headers exceed 64 KiB");
            var obj = com.google.gson.JsonParser.parseString(headers).getAsJsonObject();
            for (var e : obj.entrySet()) {
                String k = e.getKey(), lk = k.toLowerCase(java.util.Locale.ROOT);
                if (cookieHeader(k)) throw new IllegalArgumentException("Http: cookie headers are not supported");
                if (java.util.Set.of("host", "content-length", "connection", "upgrade", "expect").contains(lk)) continue;
                if (lk.equals("content-type")) hasType = true;
                b.setHeader(k, e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : e.getValue().toString());
            }
        }
        if (body != null && !hasType) b.header("Content-Type", body.startsWith("{") || body.startsWith("[") ? "application/json" : "text/plain; charset=utf-8");
        HttpRequest.BodyPublisher pub = data == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofByteArray(data);
        return b.method(method, pub).build();
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static boolean local(InetAddress address) {
        byte[] bytes = address.getAddress();
        return address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
            || address.isLinkLocalAddress() || address.isMulticastAddress()
            || address instanceof Inet6Address v6 && (v6.isIPv4CompatibleAddress() || (bytes[0] & 0xfe) == 0xfc)
            // "This network", shared carrier space and reserved IPv4 (including limited broadcast).
            || bytes.length == 4 && (bytes[0] == 0 || bytes[0] == 100 && (bytes[1] & 0xc0) == 0x40
                || (bytes[0] & 0xf0) == 0xf0);
    }

    // Scripts can name local endpoints directly. Never let a different origin pick a local
    // destination for them or receive an implicit copy of their body or custom credentials.
    static HttpRequest redirect(HttpRequest previous, int status, String location) throws IOException {
        URI from = previous.uri(), to;
        try {
            to = from.resolve(location);
            validateUri(to);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Http: invalid redirect URL");
        }
        if ("https".equalsIgnoreCase(from.getScheme()) && !"https".equalsIgnoreCase(to.getScheme()))
            throw new IOException("Http: refusing an HTTPS to HTTP redirect");
        boolean same = from.getScheme().equalsIgnoreCase(to.getScheme())
            && from.getHost().equalsIgnoreCase(to.getHost()) && port(from) == port(to);
        String method = previous.method();
        boolean drop = status == 303 || (status == 301 || status == 302) && method.equals("POST");
        if (drop && !method.equals("HEAD")) method = "GET";
        var body = drop ? HttpRequest.BodyPublishers.noBody()
            : previous.bodyPublisher().orElseGet(HttpRequest.BodyPublishers::noBody);
        if (!same) {
            if (!(method.equals("GET") || method.equals("HEAD")) || body.contentLength() != 0)
                throw new IOException("Http: cross-origin redirect would resend data");
            for (InetAddress address : InetAddress.getAllByName(to.getHost()))
                if (local(address)) throw new IOException("Http: redirect targets a local address");
            return request(to.toString(), method, null, null);
        }
        return HttpRequest.newBuilder(previous, (name, value) ->
            !drop || !name.regionMatches(true, 0, "Content-", 0, 8)).uri(to).method(method, body).build();
    }

    @FunctionalInterface
    interface Transport {
        HttpResponse<Body> send(HttpRequest request) throws IOException, InterruptedException;
    }

    // The JDK request timeout can expire at headers. Bound DNS, every redirect and body consumption
    // together. Interrupting HttpClient.send cancels the current exchange, including a stalled body.
    static CompletableFuture<HttpResponse<Body>> exchange(HttpRequest first, Transport transport, Duration timeout) {
        var result = new CompletableFuture<HttpResponse<Body>>();
        var worker = Thread.ofVirtual().name("Luancher HTTP").unstarted(() -> {
            try {
                HttpRequest next = first;
                for (int hop = 0; !result.isDone(); hop++) {
                    var response = transport.send(next);
                    if (result.isDone()) return;
                    int status = response.statusCode();
                    if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                        result.complete(response);
                        return;
                    }
                    if (hop >= MAX_REDIRECTS) throw new IOException("Http: too many redirects");
                    String location = response.headers().firstValue("location")
                        .orElseThrow(() -> new IOException("Http: missing redirect location"));
                    next = redirect(next, status, location);
                }
            } catch (Exception | LinkageError e) {
                result.completeExceptionally(e);
            }
        });
        result.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).whenComplete((reply, failure) -> {
            if (failure != null && Thread.currentThread() != worker) worker.interrupt();
        });
        worker.start();
        return result;
    }

    static HttpResponse.BodyHandler<Body> handler(boolean binary) {
        return HttpResponse.BodyHandlers.limiting(info -> HttpResponse.BodySubscribers.mapping(
            HttpResponse.BodySubscribers.ofByteArray(), bytes -> Body.decode(bytes, binary)), MAX_BYTES);
    }

    private static String failure(Throwable e) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        if (cause instanceof TimeoutException || cause instanceof java.net.http.HttpTimeoutException)
            return "HTTP request timed out";
        for (Throwable c = cause; c != null; c = c.getCause()) {
            if (c instanceof UnknownHostException || c instanceof java.nio.channels.UnresolvedAddressException)
                return "Could not resolve HTTP host";
        }
        if (cause instanceof java.net.ConnectException) return "Could not connect to HTTP host";
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("serverPing", (sc, l) -> {
            String address = str(l, 1).trim();
            if (address.isEmpty() || address.length() > 255 || !ServerAddress.isValidAddress(address))
                throw new IllegalArgumentException("ServerService.Ping: expected a Minecraft server address");
            if (QUERIES.containsKey(sc)) throw new IllegalStateException("ServerService.Ping: a query is already pending");
            QUERIES.put(sc, new Query(address));
            return LuaApi.NONE;
        });
        n.put("serverPingPoll", (sc, l) -> {
            Query query = QUERIES.get(sc);
            if (query == null) throw new IllegalStateException("ServerService.Ping: query cleared");
            boolean pending = false;
            try {
                var response = query.poll();
                pending = response == null;
                return of(response);
            } finally {
                if (!pending) {
                    QUERIES.remove(sc);
                    query.close();
                }
            }
        });
        n.put("watchConnections", (sc, l) -> {
            PacketHooks.watchConnections(sc, l.isNoneOrNil(1) || l.toBoolean(1));
            return LuaApi.NONE;
        });
        n.put("packetConnection", (sc, l) -> {
            var mc = LuaApi.mc();
            var play = mc == null ? null : mc.getConnection();
            return of(connectionInfo(play == null ? null : play.getConnection()));
        });
        // httpStart(url, method?, body?, headers?, binary?) -> request id. http(s) only, no cookies, generic User-Agent.
        n.put("httpStart", (sc, l) -> {
            String url = str(l, 1);
            if (PENDING.values().stream().filter(p -> p.owner == sc).count() >= MAX_PENDING)
                throw new IllegalStateException("Http: too many requests at once (limit " + MAX_PENDING + ")");
            String method = l.isNoneOrNil(2) ? "GET" : str(l, 2).toUpperCase(java.util.Locale.ROOT);
            HttpRequest req = request(url, method, l.isNoneOrNil(3) ? null : str(l, 3), l.isNoneOrNil(4) ? null : str(l, 4));
            boolean binary = l.toBoolean(5);
            var handler = handler(binary);
            var f = exchange(req, request -> Client.INSTANCE.send(request, handler), REQUEST_TIMEOUT);
            int id = nextId++;
            PENDING.put(id, new Pending(sc, f));
            return of((double) id);
        });
        n.put("httpCancel", (sc, l) -> {
            int id = (int) l.toNumber(1);
            Pending request = PENDING.get(id);
            // A completed response may still be waiting for its first poll. Preserve it for Await.
            if (request == null || request.owner != sc || !request.future.cancel(true)) return of(false);
            PENDING.remove(id, request);
            return of(true);
        });
        // httpPoll(id) -> nil while running, then (true, status, body, headers, byteLength) or (false, error)
        n.put("httpPoll", (sc, l) -> {
            int id = (int) l.toNumber(1);
            Pending p = PENDING.get(id);
            if (p == null || p.owner != sc) return of(false, "unknown request");
            if (!p.future.isDone()) return of(NIL);
            PENDING.remove(id);
            try {
                HttpResponse<Body> response = p.future.join();
                Map<String, Object> headers = new LinkedHashMap<>();
                response.headers().map().forEach((k, v) -> {
                    if (!cookieHeader(k)) headers.put(k.toLowerCase(java.util.Locale.ROOT), String.join(", ", v));
                });
                return of(true, response.statusCode(), response.body().text, headers, response.body().length);
            } catch (Exception e) {
                return of(false, failure(e));
            }
        });

        // ------------------------------------------------------------ require
        // readModule(name) -> source, path. Looks in scripts/, scripts/libraries/, scripts/lib/, scripts/imports/ and (old) scripts/addons/ (".lua" optional).
        n.put("readModule", (sc, l) -> readModule(ScriptManager.scriptsDir(), str(l, 1), 16 * 1024 * 1024));

        // ------------------------------------------------------------ effects
        n.put("effectList", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (MobEffectInstance e : player().getActiveEffects()) out.add(effectMap(e));
            return of(out);
        });
    }

    // Match FileService's 16 MiB ceiling. Resolve against the physical scripts directory before reading.
    static Object[] readModule(Path scripts, String requested, int limit) {
        String name = requested.replace('\\', '/');
        // 0.6.0 normalized dots before stripping one extension, so /lua and /mlua were aliases.
        if (name.endsWith(".lua") || name.endsWith("/lua")) name = name.substring(0, name.length() - 4);
        else if (name.endsWith(".mlua") || name.endsWith("/mlua")) name = name.substring(0, name.length() - 5);
        name = name.replace('.', '/');
        if (name.isBlank() || name.contains(":") || name.startsWith("/") || name.endsWith("/") || name.contains("//"))
            throw new IllegalArgumentException("require: expected a relative module name");
        try {
            // Use the script browser's checks for every segment, including scripts itself.
            // A real-path prefix alone cannot distinguish a second hard link to a file.
            var disk = new ScriptFiles(scripts);
            for (String dir : new String[] {"", "libraries/", "lib/", "imports/", "addons/"}) {
                for (String ext : new String[] {".lua", ".mlua"}) {
                    String relative = dir + name + ext;
                    Path file = disk.child(relative);
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                    try (var ch = Files.newByteChannel(file, LinkOption.NOFOLLOW_LINKS)) {
                        long size = ch.size();
                        if (size > limit) throw new IllegalArgumentException("require: module exceeds " + limit + " bytes");
                        ByteBuffer data = ByteBuffer.allocate((int) size);
                        while (data.hasRemaining()) {
                            if (ch.read(data) < 0) throw new IOException("module changed while reading");
                        }
                        if (ch.size() != size) throw new IOException("module changed while reading");
                        String src = StandardCharsets.UTF_8.newDecoder().decode(data.flip()).toString();
                        if (src.startsWith("\uFEFF")) src = src.substring(1);
                        return of(src, relative);
                    }
                }
            }
            return of(NIL);
        } catch (IOException e) {
            throw new IllegalStateException("require: could not read " + requested + ": " + e.getMessage(), e);
        }
    }

    static Map<String, Object> effectMap(MobEffectInstance e) {
        Map<String, Object> m = new LinkedHashMap<>();
        var effect = e.getEffect().value();
        m.put("id", e.getEffect().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
        m.put("name", effect.getDisplayName().getString());
        m.put("level", e.getAmplifier() + 1);
        m.put("ticks", e.getDuration());
        m.put("seconds", e.isInfiniteDuration() ? -1.0 : e.getDuration() / 20.0);
        m.put("infinite", e.isInfiniteDuration());
        m.put("ambient", e.isAmbient());
        m.put("visible", e.isVisible());
        m.put("category", effect.getCategory().name().toLowerCase(java.util.Locale.ROOT));
        m.put("beneficial", effect.isBeneficial());
        m.put("color", (double) (effect.getColor() & 0xFFFFFF));
        return m;
    }
}
