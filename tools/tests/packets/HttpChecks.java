package dev.luancher.mod;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.UnknownHostException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.luancher.mod.PacketChecks.check;

/** Transport doubles and literal IP addresses only. No DNS queries or sockets. */
final class HttpChecks {
    private static final Duration LIMIT = Duration.ofSeconds(3);
    private static final String URL = "https://example.invalid/start";

    @SuppressWarnings("unchecked")
    private static HttpResponse<NetApi.Body> reply(int status, String location) {
        return (HttpResponse<NetApi.Body>) Proxy.newProxyInstance(HttpChecks.class.getClassLoader(),
            new Class<?>[]{HttpResponse.class}, (obj, method, args) -> switch (method.getName()) {
                case "headers" -> HttpHeaders.of(Map.of("Location", List.of(location)), (k, v) -> true);
                case "statusCode" -> status;
                default -> throw new AssertionError(method.getName());
            });
    }

    private static void rejected(HttpRequest request, int code, String location) throws Exception {
        try {
            NetApi.redirect(request, code, location);
            throw new AssertionError("accepted " + location);
        } catch (IOException expected) {
            check(expected.getMessage().contains("Http:"), "redirect diagnostic");
        }
    }

    private static void stalled(HttpRequest request, boolean cancel) throws Exception {
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var work = NetApi.exchange(request, r -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
                throw new AssertionError("body unexpectedly finished");
            } finally { stopped.countDown(); }
        }, cancel ? LIMIT : Duration.ofMillis(500));
        check(started.await(2, TimeUnit.SECONDS), "HTTP worker did not start");
        if (cancel) check(work.cancel(true), "cancel HTTP worker");
        else {
            try {
                work.get(2, TimeUnit.SECONDS);
                throw new AssertionError("stalled body completed");
            } catch (ExecutionException ex) {
                check(ex.getCause() instanceof TimeoutException, "HTTP deadline");
            }
        }
        check(stopped.await(2, TimeUnit.SECONDS), "HTTP worker outlived cancellation");
    }

    static void run() throws Exception {
        String headers = "{\"X-Test-Key\":\"private\",\"Authorization\":\"test\"}";
        var post = NetApi.request(URL, "POST", "text", headers);
        var get = NetApi.request(URL, "GET", null, headers);
        var same = NetApi.redirect(post, 307, "/next");
        check(same.method().equals("POST") && same.uri().getPath().equals("/next")
            && same.bodyPublisher().orElseThrow().contentLength() == 4 && same.headers().firstValue("X-Test-Key").isPresent(),
            "same-origin resend");
        var other = NetApi.redirect(post, 303, "https://192.0.2.1/next");
        check(other.method().equals("GET") && other.bodyPublisher().orElseThrow().contentLength() == 0
            && other.headers().firstValue("X-Test-Key").isEmpty() && other.headers().firstValue("Authorization").isEmpty(),
            "cross-origin body and headers");
        check(NetApi.redirect(NetApi.request(URL, "HEAD", null, null), 303, "/").method().equals("HEAD"), "HEAD redirect");
        for (String local : List.of("127.0.0.1", "[::1]", "[fc00::1]", "169.254.1.1",
                "192.168.1.2", "10.1.2.3", "172.16.0.1", "0.0.0.0", "100.64.0.1",
                "0.0.0.1", "255.255.255.255", "[::127.0.0.1]", "[::ffff:10.0.0.2]")) {
            NetApi.request("https://" + local, "GET", null, null);
            rejected(get, 302, "https://" + local);
        }
        rejected(get, 302, "http://127.1");
        rejected(post, 308, "https://192.0.2.1");
        rejected(get, 301, "http://example.invalid");
        rejected(get, 302, "file:///test");
        rejected(get, 302, "https://x@192.0.2.1");
        for (String bad : List.of("https:///path", "http://host:99999", "https://host:0", "https://x@y")) {
            try {
                NetApi.request(bad, "GET", null, null);
                throw new AssertionError("invalid URL accepted");
            } catch (IllegalArgumentException expected) { check(expected.getMessage().startsWith("Http:"), "URL diagnostic"); }
        }
        try {
            NetApi.request(URL, "GET", null, "€".repeat(22000));
            throw new AssertionError("oversized UTF-8 headers");
        } catch (IllegalArgumentException e) { check(e.getMessage().contains("64 KiB"), "header limit"); }

        var attempts = new AtomicInteger();
        var redirect = reply(302, "/next");
        var ok = reply(200, "");
        var chain = NetApi.exchange(get, r -> attempts.getAndIncrement() == 0 ? redirect : ok, LIMIT);
        check(chain.get(2, TimeUnit.SECONDS) == ok && attempts.get() == 2, "HTTP chain");
        attempts.set(0);
        try {
            NetApi.exchange(get, r -> { attempts.incrementAndGet(); return redirect; }, LIMIT).get(2, TimeUnit.SECONDS);
            throw new AssertionError("redirect loop");
        } catch (ExecutionException ex) {
            check(attempts.get() == 5 && ex.getCause().getMessage().contains("too many"), "redirect bound");
        }
        try {
            NetApi.exchange(get, r -> { throw new UnknownHostException(); }, LIMIT).get(2, TimeUnit.SECONDS);
            throw new AssertionError("missing network");
        } catch (ExecutionException ex) { check(ex.getCause() instanceof UnknownHostException, "DNS failure"); }
        stalled(get, false);
        stalled(get, true);

        var limited = NetApi.handler(false).apply(new HttpResponse.ResponseInfo() {
            public int statusCode() { return 200; }
            public java.net.http.HttpClient.Version version() { return java.net.http.HttpClient.Version.HTTP_1_1; }
            public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
        });
        limited.onSubscribe(new Flow.Subscription() {
            public void request(long n) {}
            public void cancel() {}
        });
        var block = ByteBuffer.allocate(1024 * 1024);
        for (int i = 0; i < 8; i++) limited.onNext(List.of(block.duplicate()));
        check(!limited.getBody().toCompletableFuture().isDone(), "8 MiB boundary");
        limited.onNext(List.of(ByteBuffer.allocate(1)));
        check(limited.getBody().toCompletableFuture().isCompletedExceptionally(), "response over 8 MiB");
        System.out.println("PASS HTTP redirect policy, cancellation, deadline, offline host and body limits");
    }
}
