package dev.luancher.mod;

import net.minecraft.world.effect.MobEffectInstance;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;
import static dev.luancher.mod.LuaApi.str;

/**
 * HttpService (download only: GET requests, nothing about the player is sent) and EffectService natives.
 */
final class NetApi {
    private NetApi() {}

    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_PENDING = 16;
    private static final HttpClient CLIENT = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    private record Pending(LuaScript owner, CompletableFuture<Map<String, Object>> future) {}

    private static final Map<Integer, Pending> PENDING = new ConcurrentHashMap<>();
    private static int nextId = 1;

    static boolean owns(LuaScript s) {
        for (var p : PENDING.values()) if (p.owner == s) return true;
        return false;
    }

    static void releaseOwnedBy(LuaScript s) {
        PENDING.entrySet().removeIf(e -> {
            if (s != null && e.getValue().owner != s) return false;
            e.getValue().future.cancel(true);
            return true;
        });
    }

    static void register(Map<String, LuaApi.Native> n) {
        // httpStart(url, method?, body?, headers?) -> request id. http(s) only, no cookies, generic User-Agent.
        n.put("httpStart", (sc, l) -> {
            String url = str(l, 1);
            URI uri;
            try {
                uri = URI.create(url);
            } catch (Exception e) {
                throw new IllegalArgumentException("HttpGet: invalid URL: " + url);
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) throw new IllegalArgumentException("HttpGet: only http:// and https:// URLs");
            if (PENDING.values().stream().filter(p -> p.owner == sc).count() >= MAX_PENDING)
                throw new IllegalStateException("HttpGet: too many requests at once (limit " + MAX_PENDING + ")");
            // httpStart(url, method?, body?, headersJson?): GET, POST, PUT, PATCH, DELETE, HEAD.
            String method = l.isNoneOrNil(2) ? "GET" : str(l, 2).toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD").contains(method))
                throw new IllegalArgumentException("Http: unknown method " + method);
            String body = l.isNoneOrNil(3) ? null : str(l, 3);
            if (body != null && body.length() > MAX_BYTES) throw new IllegalArgumentException("Http: the body is larger than 8 MB");
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                .header("User-Agent", "Luancher-Lua/1.0").header("Accept", "*/*");
            boolean hasType = false;
            if (!l.isNoneOrNil(4)) {
                var obj = com.google.gson.JsonParser.parseString(str(l, 4)).getAsJsonObject();
                for (var e : obj.entrySet()) {
                    String k = e.getKey(), lk = k.toLowerCase(java.util.Locale.ROOT);
                    if (java.util.Set.of("host", "content-length", "connection", "upgrade", "expect").contains(lk)) continue;
                    if (lk.equals("content-type")) hasType = true;
                    b.setHeader(k, e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : e.getValue().toString());
                }
            }
            if (body != null && !hasType) b.header("Content-Type", body.startsWith("{") || body.startsWith("[") ? "application/json" : "text/plain; charset=utf-8");
            HttpRequest.BodyPublisher pub = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, java.nio.charset.StandardCharsets.UTF_8);
            HttpRequest req = b.method(method, pub).build();
            CompletableFuture<Map<String, Object>> f = CLIENT.sendAsync(req, HttpResponse.BodyHandlers.ofInputStream()).thenApply(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("status", r.statusCode());
                try (var in = r.body()) {
                    byte[] data = in.readNBytes(MAX_BYTES + 1);
                    if (data.length > MAX_BYTES) throw new IllegalStateException("response larger than 8 MB");
                    m.put("body", new String(data, java.nio.charset.StandardCharsets.UTF_8));
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                Map<String, Object> headers = new LinkedHashMap<>();
                r.headers().map().forEach((k, v) -> headers.put(k.toLowerCase(java.util.Locale.ROOT), String.join(", ", v)));
                m.put("headers", headers);
                return m;
            });
            int id = nextId++;
            PENDING.put(id, new Pending(sc, f));
            return of((double) id);
        });
        // httpPoll(id) -> nil while running; then (true, status, body, headers) or (false, error)
        n.put("httpPoll", (sc, l) -> {
            int id = (int) l.toNumber(1);
            Pending p = PENDING.get(id);
            if (p == null || p.owner != sc) return of(false, "unknown request");
            if (!p.future.isDone()) return of(NIL);
            PENDING.remove(id);
            try {
                Map<String, Object> m = p.future.join();
                return of(true, m.get("status"), m.get("body"), m.get("headers"));
            } catch (Exception e) {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                return of(false, c.getMessage() == null ? c.toString() : c.getMessage());
            }
        });

        // ------------------------------------------------------------ require
        // readModule(name) -> source, path. Looks in scripts/, scripts/libraries/, scripts/lib/, scripts/imports/ and (old) scripts/addons/ (".lua" optional).
        n.put("readModule", (sc, l) -> {
            String name = str(l, 1).replace('\\', '/').replace('.', '/');
            if (name.endsWith("/lua")) name = name.substring(0, name.length() - 4);
            else if (name.endsWith("/mlua")) name = name.substring(0, name.length() - 5);
            if (name.isEmpty() || name.contains("..") || name.startsWith("/")) throw new IllegalArgumentException("require: bad module name");
            java.nio.file.Path root = ScriptManager.scriptsDir().toAbsolutePath().normalize();
            for (String dir : new String[] {"", "libraries/", "lib/", "imports/", "addons/"}) for (String ext : new String[] {".lua", ".mlua"}) {
                java.nio.file.Path f = root.resolve(dir + name + ext).normalize();
                if (!f.startsWith(root)) continue;
                if (java.nio.file.Files.isRegularFile(f)) {
                    try {
                        String src = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
                        if (!src.isEmpty() && src.charAt(0) == '\uFEFF') src = src.substring(1);
                        return of(src, root.relativize(f).toString().replace('\\', '/'));
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("require: could not read " + f.getFileName() + ": " + e.getMessage());
                    }
                }
            }
            return of(NIL);
        });

        // ------------------------------------------------------------ effects
        n.put("effectList", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (MobEffectInstance e : player().getActiveEffects()) out.add(effectMap(e));
            return of(out);
        });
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
