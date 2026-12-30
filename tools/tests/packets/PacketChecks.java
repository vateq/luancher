package dev.luancher.mod;

import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.RunningOnDifferentThreadException;
import party.iroiro.luajava.JFunction;
import party.iroiro.luajava.lua51.Lua51;

import java.lang.reflect.Proxy;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Runs without the client, menus, external HTTP, server connections or a writable user profile. */
public final class PacketChecks {
    static final Path TESTS = Path.of("tools/tests/packets");
    static final ClientboundSetHealthPacket HEALTH = new ClientboundSetHealthPacket(15f, 8, 2f);
    static final ClientboundContainerClosePacket CLOSE = new ClientboundContainerClosePacket(4);
    static final LuaScript owner = new LuaScript("packet-tests", null, true);
    static final LuaScript second = new LuaScript("other", null, true);

    static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    static void set(LuaScript script, String name, Object value) throws Exception {
        var field = LuaScript.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(script, value);
    }

    static void setup(Lua51 lua, LuaScript owner) throws Exception {
        lua.openLibraries();
        for (String name : List.of("services", "enums", "ui", "prelude", "tools")) {
            String dir = name.equals("tools") ? "launcher-app/resources/imports/" : "lua-mod/src/main/resources/assets/luancher/lua/";
            lua.load(Files.readString(Path.of(dir + name + ".lua")));
            lua.setGlobal(name + "Chunk");
        }
        set(owner, "status", LuaScript.Status.RUNNING);
        set(second, "status", LuaScript.Status.RUNNING);
        owner.lua = lua;
        set(owner, "deadline", Long.MAX_VALUE);
        var natives = new LinkedHashMap<String, LuaApi.Native>();
        PacketSpy.register(natives);
        PacketHookApi.register(natives);
        NetApi.register(natives);
        Events.register(natives);
        VersionSpoof.register(natives);
        natives.put("packetTypes", (sc, l) -> LuaApi.of(LuancherApi.packetTypes()));
        lua.newTable();
        natives.forEach((key, fn) -> {
            lua.push((JFunction) l -> {
                try {
                    Object[] values = fn.call(owner, l);
                    l.push(true);
                    for (Object value : values) LuaApi.pushValue(l, value);
                    return values.length + 1;
                } catch (Throwable ex) {
                    l.push(false);
                    l.push(ex.toString());
                    return 2;
                }
            });
            lua.setField(-2, key);
        });
        lua.setGlobal("bridge");
        lua.run(Files.readString(TESTS.resolve("setup.lua")));
        lua.getGlobal("dispatch");
        set(owner, "dispatchRef", lua.ref());
    }

    static void decisions(Lua51 lua) throws Exception {
        lua.run("""
            events = {}
            ps.SetEventFilter("health", "in")
            ps.PacketReceived:Connect(function(p) events[#events + 1] = p end)
            first = hooks.HookPacket("set_health", function(p)
              assert(p.Direction == "Incoming")
              assert(p:Get("health") == 15 and rawget(p, "Fields") == nil)
              assert(p:Get("unknown") == nil and select("#", p:Get("unknown")) == 1)
              p:Set("health", 12)
              assert(p:Get("health") == 12 and rawget(p, "Fields") == nil and p.Fields.health == 12)
              assert(p.Fields.food == 8 and p:Get("food") == 8)
            end, "in")
            second = hooks.HookPacket("set_health", function(p) return {health = 9} end, "in")
            ps.StartCapture()
            """);
        var wrapped = (ClientboundBundlePacket) PacketHooks.handleIncoming(new ClientboundBundlePacket(List.of(CLOSE, HEALTH)), 0, 0);
        int i = 0;
        for (var child : wrapped.subPackets()) {
            var c = (PacketHookApi.Incoming) child;
            check(c.index() == ++i && c.parent() > 0, "bundle child metadata");
            var result = PacketHooks.handleIncoming(c.packet(), c.parent(), c.index());
            if (i == 1) check(result == CLOSE, "unchanged child");
            if (i == 2) check(((ClientboundSetHealthPacket) result).getHealth() == 9, "hook order");
        }
        check(i == 2, "bundle size");
        PacketHooks.drain();
        owner.tick();
        lua.run("""
            local a = ps.GetPackets()
            local p = events[1]
            assert(#a == 3 and #events == 1 and p.Id == a[3].Id and p.Modified and p.Bundled)
            assert(p.BundleId == a[1].Id and p.BundleIndex == 2 and ps.GetField(p, "health") == 9)
            assert(#ps.GetPackets{bundled = true, modified = false} == 1)
            local s = ps.GetChanges(p).Steps
            assert(#s == 2 and s[1].HookId == first.Id and s[2].HookId == second.Id)
            assert(s[1].Fields[1].Before == 15 and s[1].Fields[1].After == 12 and s[2].Fields[1].After == 9)
            second:Unhook()
            stop = hooks.HookPacket("set_health", function(p) p:Cancel() end)
            """);
        check(PacketHooks.handleIncoming(HEALTH, 0, 0) == null, "cancel");
        lua.run("ps.Block('set_health', 'in')");
        check(PacketHooks.handleIncoming(HEALTH, 0, 0) == null, "block");
        PacketHooks.drain();
        owner.tick();
        lua.run("""
            assert(events[2].Blocked and events[2].Reason == "HookPacket" and events[2].HookId == stop.Id)
            assert(events[3].Reason == "Block" and ps.GetInfo(events[3]).Blocked)
            assert(#ps.GetChanges(events[2]).Steps == 1 and ps.GetField(events[2], "health") == 15)
            ps.Unblock("set_health", "in")
            hooks.UnhookAll()
            hooks.HookPacket("bundle", function(p)
              local children = p:Get("packets")
              assert(children == p:Get("packets") and children == p.Fields.packets)
              return {packets = {{Class = "ClientboundSetHealthPacket", Fields = {health = 7}}}}
            end, "in")
            """);
        var edited = (ClientboundBundlePacket) PacketHooks.handleIncoming(new ClientboundBundlePacket(List.of(CLOSE)), 0, 0);
        var only = (PacketHookApi.Incoming) edited.subPackets().iterator().next();
        check(((ClientboundSetHealthPacket) only.packet()).getHealth() == 7, "bundle rewrite");
        lua.run("""
            hooks.UnhookAll()
            hooks.HookPacket("health", function(p) p:Cancel() error("expected error") end)
            """);
        check(PacketHooks.handleIncoming(HEALTH, 0, 0) == HEALTH, "Lua error passes original");
        lua.run("""
            assert(#logs == 1 and logs[1]:find("expected error"))
            logs = {}
            hooks.UnhookAll()
            hooks.HookPacket("set_health", function(p) p:Set("healt", 2) end)
            """);
        check(PacketHooks.handleIncoming(HEALTH, 0, 0) == HEALTH, "invalid field passes original");
        set(owner, "depth", 1);
        check(PacketHooks.handleIncoming(HEALTH, 0, 0) == HEALTH, "busy hook passes original");
        set(owner, "depth", 0);
        lua.run("""
            assert(ps.GetEventStats().Busy == 1)
            hooks.UnhookAll()
            hooks.HookPacket('chat_command',function(p) assert(p.Direction == 'Outgoing' and not p.Bundled); p:Set('command','valid') end,'out')
            hooks.HookPacket('chat_command',function(p) p:Set('command',string.rep('x',70000)) end,'out')
            """);
        var run = PacketHookApi.class.getDeclaredMethod("run", Packet.class, boolean.class, long.class, int.class, PacketSpy.Trace.class);
        run.setAccessible(true);
        var cmd = (ServerboundChatCommandPacket) run.invoke(null, new ServerboundChatCommandPacket("ok"), true, 0L, 0, new PacketSpy.Trace());
        check(cmd.command().equals("valid"), "codec error retains last valid edit");
        check(LuaLog.snapshot().stream().anyMatch(x -> x.text().contains("ignored edit to chat_command")), "codec diagnostic");
        lua.run("hooks.UnhookAll();ps.StopCapture();ps.ClearCapture();ps.StopListening()");
        PacketHooks.releaseListeners(owner);
        System.out.println("PASS bundles, edits, capture ids, cancellation, busy and errors");
    }

    static void delivery(Lua51 lua) throws InterruptedException {
        PacketHooks.subscribe(owner, true, "close", false);
        PacketHooks.subscribe(second, true, "health", false);
        Runnable produce = () -> {
            for (int i = 0; i < 5000; i++) PacketHooks.onIncoming(CLOSE, null);
        };
        var firstProducer = new Thread(produce);
        var secondProducer = new Thread(produce);
        firstProducer.start();
        secondProducer.start();
        firstProducer.join();
        secondProducer.join();
        PacketHooks.onIncoming(HEALTH, null);
        check(((Number) PacketHooks.eventStats(owner).get("Queued")).intValue() == 2000, "queue bound");
        check(((Number) PacketHooks.eventStats(owner).get("Dropped")).intValue() == 8000, "concurrent overflow");
        check(((Number) PacketHooks.eventStats(second).get("Queued")).intValue() == 1, "concurrent filters");
        PacketHooks.releaseListeners(owner);
        PacketHooks.releaseListeners(second);
        lua.run("""
            events = {}
            ps.SetEventFilter("set_health", "in")
            ps.PacketReceived:Connect(function() end)
            """);
        PacketHooks.subscribe(second, true, "close", false);
        check(!PacketHooks.needsGameThread(CLOSE, "unrelated"), "filter");
        for (int i = 0; i < 2300; i++) PacketHooks.handleIncoming(HEALTH, 0, 0);
        PacketHooks.handleIncoming(CLOSE, 0, 0);
        check(((Number) PacketHooks.eventStats(second).get("Queued")).intValue() == 1, "private queues");
        PacketHooks.releaseListeners(second);
        for (int i = 0; i < 12; i++) owner.queue("unrelated");
        PacketHooks.drain();
        owner.tick();
        PacketHooks.drain();
        lua.run("""
            local s = ps.GetEventStats()
            assert(#events == 500 and s.Delivered == 500 and s.Dropped == 1800)
            assert(s.QueueDropped == 300 and s.ScriptDropped == 1500 and events[1].Id == nil)
            local ok, err = pcall(ps.Resend, events[1])
            assert(not ok and err:find("StartCapture") and err:find("HookPacket"))
            """);
        for (int i = 0; i < 600; i++) PacketHooks.handleIncoming(HEALTH, 0, 0);
        PacketHooks.drain();
        owner.tick();
        PacketHooks.drain();
        check(LuaLog.snapshot().stream().filter(e -> e.text().contains("PacketService dropped")).count() == 1, "warn once");
        lua.run("assert(ps.GetEventStats().Dropped == 1888); ps.StopListening()");
        PacketHooks.releaseListeners(owner);
        lua.run("assert(ps.GetEventStats().Dropped == 0)");
        PacketHooks.rule(owner, false, "set_health", true);
        PacketHooks.rule(second, false, "set_health", true);
        lua.run("assert(ps.GetBlocks()[1].Mine and ps.GetBlocks()[1].Owners == 2)");
        PacketHooks.releaseListeners(owner);
        check(PacketHooks.BLOCK_IN.contains("set_health"), "shared block retained");
        PacketHooks.releaseListeners(second);
        check(PacketHooks.BLOCK_IN.isEmpty(), "last block released");
        System.out.println("PASS event delivery, overflow and owner cleanup");
    }

    static void history(Lua51 lua) throws Exception {
        PacketSpy.start(second, 100);
        lua.run("ps.StartCapture({Budget = 2})");
        PacketSpy.capture(new ClientboundBundlePacket(List.of(CLOSE, HEALTH)), "bundle", false, false, false, 0, 0, null);
        lua.run("assert(ps.GetCaptureInfo().Count == 1)");
        PacketHooks.handleIncoming(CLOSE, 0, 0);
        lua.run("""
            local page = ps.GetPage()
            assert(#page.Packets == 1 and page.Missed == 1 and page.Packets[1].Name == "container_close")
            assert(ps.GetCaptureInfo().Count == 1 and #ps.GetPackets() == 1)
            ps.ClearCapture()
            """);
        PacketSpy.releaseOwnedBy(second);
        lua.run("ps.StartCapture({Budget = 3}); cursor = ps.GetCaptureInfo().Cursor");
        for (int i = 0; i < 5; i++) {
            PacketSpy.keep(CLOSE, false, owner, 0, 0);
            PacketHooks.handleIncoming(HEALTH, 0, 0);
        }
        lua.run("""
            local one = ps.GetPage(cursor, 2)
            assert(one.Missed == 2 and one.HasMore and not one.Reset and #one.Packets == 2)
            local two = ps.GetPage(one.Cursor, 2)
            assert(two.Missed == 0 and not two.HasMore and #two.Packets == 1)
            assert(one.Packets[2].Id < two.Packets[1].Id and ps.GetCaptureInfo().Count == 3)
            ps.ClearCapture()
            assert(ps.GetPage(two.Cursor).Reset)
            ps.StartCapture()
            """);
        var failed = new AtomicReference<Throwable>();
        Runnable work = () -> {
            try {
                for (int i = 0; i < 18000; i++) PacketHooks.onIncoming(CLOSE, null);
            } catch (Throwable t) { failed.set(t); }
        };
        var first = new Thread(work);
        var secondThread = new Thread(work);
        first.start();
        secondThread.start();
        first.join();
        secondThread.join();
        if (failed.get() != null) throw new AssertionError(failed.get());
        for (int i = 0; i < 3000; i++) PacketSpy.keep(HEALTH, false, owner, 0, 0);
        lua.run("""
            ps.StopCapture()
            local s = ps.GetCaptureInfo()
            assert(s.Total == 36000 and s.Count == 20000)
            local first = ps.GetPage(nil, 1000)
            assert(first.Missed == 16000 and first.HasMore)
            local prev = 0
            for _, p in ipairs(first.Packets) do assert(p.Id > prev) prev = p.Id end
            assert(#ps.GetPackets{since = prev, limit = 2} == 2)
            assert(not ps.GetPackets{direction = "out"}[1])
            """);
        PacketSpy.releaseOwnedBy(owner);
        lua.run("assert(ps.GetCaptureInfo().Count == 0)");
        PacketHooks.posThisTick = true;
        PacketHooks.sendMove(new ServerboundMovePlayerPacket.Pos(1, 2, 3, true, false), owner);
        check(PacketHooks.owns(owner), "queued position");
        PacketHooks.worldChanged();
        check(!PacketHooks.owns(owner), "stale position cleared");
        PacketHooks.reset();
        System.out.println("PASS paged capture, 36000 entries on two threads and world reset");
    }

    static void measure(String mode) {
        var outgoing = new ServerboundSetCarriedItemPacket(2);
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        for (int pass = 0; pass < 2; pass++) {
            long start = mx.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < 100000; i++) {
                check(!PacketHooks.needsGameThread(CLOSE, "container_close"), "direct route");
                check(PacketHooks.onIncoming(CLOSE, null) == CLOSE, "incoming identity");
                check(PacketHooks.onOutgoing(outgoing) == outgoing, "outgoing identity");
            }
            long bytes = mx.getCurrentThreadAllocatedBytes() - start;
            if (pass == 1) System.out.println(mode + ", bytes allocated in 100000 pairs: " + bytes);
        }
    }

    // The test listener stands in for ClientPacketListener. No Minecraft instance is constructed.
    static void processor(Lua51 lua) throws Exception {
        measure("No subscriptions");
        lua.run("hooks.HookPacket('set_health', function(p) p:Set('health', 16) end, 'in')");
        check(!PacketHooks.needsGameThread(CLOSE, "container_close"), "narrow hook");
        check(!PacketHooks.needsGameThread(new ClientboundBundlePacket(List.of(CLOSE)), "bundle"), "unrelated bundle");
        measure("Unmatched path");
        lua.run("hooks.UnhookAll(); hooks.HookPacket('set_health', function(p) p:Set('health', 16) end)");
        check(!PacketHookApi.interested(new ServerboundSetCarriedItemPacket(2), "set_carried_item", true),
            "default hook filters outgoing packets too");
        measure("Unmatched bidirectional hook");
        try (var queue = new PacketProcessor(Thread.currentThread())) {
            PacketListener listener = new PacketListener() {
                public PacketFlow flow() { return PacketFlow.CLIENTBOUND; }
                public ConnectionProtocol protocol() { return ConnectionProtocol.PLAY; }
                public void onDisconnect(DisconnectionDetails details) { throw new AssertionError(); }
                public boolean isAcceptingMessages() { return true; }
            };
            List<String> order = new ArrayList<>();
            var failed = new AtomicReference<Throwable>();
            class Queued implements Packet<PacketListener> {
                final Packet<?> raw;
                Queued(Packet<?> packet) { raw = packet; }
                @SuppressWarnings({"unchecked", "rawtypes"})
                public PacketType<? extends Packet<PacketListener>> type() { return (PacketType) raw.type(); }
                public void handle(PacketListener target) {
                    PacketUtils.ensureRunningOnSameThread(this, target, queue);
                    check(queue.isSameThread(), "wrong thread");
                    var packet = raw == HEALTH ? PacketHooks.handleIncoming(raw, 0, 0) : raw;
                    order.add(PacketHooks.name(packet) + (packet instanceof ClientboundSetHealthPacket h ? "=" + h.getHealth() : ""));
                }
            }
            var transfer = new ClientboundTransferPacket("example.invalid", 25565);
            check(!PacketHookApi.canHook(transfer, "transfer"), "transfer stays native");
            check(!PacketHookApi.canHook(ClientboundStartConfigurationPacket.INSTANCE, "start_configuration"), "terminal");
            var worker = new Thread(() -> {
                try {
                    for (var raw : List.<Packet<?>>of(CLOSE, HEALTH, ClientboundStartConfigurationPacket.INSTANCE, transfer)) {
                        try {
                            new Queued(raw).handle(listener);
                            throw new AssertionError("not queued");
                        } catch (RunningOnDifferentThreadException expected) { }
                    }
                } catch (Throwable t) { failed.set(t); }
            });
            worker.start();
            worker.join();
            if (failed.get() != null) throw new AssertionError(failed.get());
            check(order.isEmpty(), "handler ran early");
            queue.processQueuedPackets();
            check(order.equals(List.of("container_close", "set_health=16.0", "start_configuration", "transfer")), "FIFO");
        }
        lua.run("hooks.UnhookAll()");
        // A modded bundle may expose the very same iterator on every call.
        var stream = List.<Packet<? super ClientGamePacketListener>>of(CLOSE, HEALTH).iterator();
        var once = new ClientboundBundlePacket(() -> stream);
        check(PacketHooks.needsGameThread(once, "bundle") && stream.hasNext(), "network probe consumed a child");
        PacketSpy.start(owner, 200);
        var replay = (ClientboundBundlePacket) PacketHooks.handleIncoming(once, 0, 0);
        var children = replay.subPackets().iterator();
        check(((PacketHookApi.Incoming) children.next()).packet() == CLOSE
            && ((PacketHookApi.Incoming) children.next()).packet() == HEALTH && !children.hasNext(), "one-shot bundle");
        PacketSpy.releaseOwnedBy(owner);
        System.out.println("PASS network to game FIFO, one-shot bundles and transition routing");
    }

    @SuppressWarnings("unchecked")
    static void http(Lua51 lua) throws Exception {
        String url = "https://example.invalid/";
        for (String method : List.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD"))
            check(NetApi.request(url, method, null, null).method().equals(method), "HTTP method");
        for (String header : List.of("coOkIe", "Cookie2", "Set-Cookie", "Set-Cookie2")) {
            try {
                NetApi.request(url, "POST", "{}", "{\"" + header + "\":\"x=y\"}");
                throw new AssertionError("accepted cookie header");
            } catch (IllegalArgumentException ex) { check(ex.getMessage().contains("cookie"), "cookie rejection"); }
        }
        try {
            NetApi.request(url, "POST", "€".repeat(2796203), null);
            throw new AssertionError("oversized UTF-8 request");
        } catch (IllegalArgumentException ex) { check(ex.getMessage().contains("8 MiB"), "body limit"); }
        var field = NetApi.class.getDeclaredField("PENDING");
        field.setAccessible(true);
        var pending = (Map<Integer, Object>) field.get(null);
        var ctor = Class.forName(NetApi.class.getName() + "$Pending").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        var a = new CompletableFuture<HttpResponse<NetApi.Body>>();
        var b = new CompletableFuture<HttpResponse<NetApi.Body>>();
        pending.put(1, ctor.newInstance(owner, a));
        pending.put(2, ctor.newInstance(second, b));
        lua.run("""
            local h = Services.HttpService
            assert(not h.Get("offline").Success and not h.Post("offline", false).Success)
            nextHttpId = -1
            local headers = {["content-type"] = "old", coOkIe = "private"}
            pcall(h.PostAsync, "mock://http", "test", "text/plain", headers)
            assert(headers.coOkIe == "private" and headers["content-type"] == "old")
            assert(lastRequest.headers == '{"Content-Type":"text/plain"}')
            h.Request({Url = "mock://http", Body = false, Headers = headers})
            assert(lastRequest.body == "false" and not lastRequest.headers:find("private"))
            local failed = h.Request({Url = "mock://http"})
            assert(failed.Status == "Failed" and failed:Await().StatusMessage:find("poll test error"))
            nextHttpId = 1
            local job = h.Request({Url = "mock://http"})
            assert(job.Status == "Pending" and not job:Poll())
            assert(job:Cancel() and not job:Cancel() and job:Await().Cancelled)
            local ok, cancelled = bridge.httpCancel(2)
            assert(ok and not cancelled)
            dispatch("tick")
            """);
        check(a.isCancelled() && !b.isCancelled() && !NetApi.owns(owner), "HTTP cancellation scope");
        NetApi.releaseOwnedBy(second);
        check(b.isCancelled() && pending.isEmpty(), "HTTP clear");
        byte[] binary = new byte[65539];
        for (int i = 0; i < binary.length; i++) binary[i] = (byte) i;
        var response = (HttpResponse<NetApi.Body>) Proxy.newProxyInstance(PacketChecks.class.getClassLoader(), new Class<?>[]{HttpResponse.class},
            (obj, method, args) -> switch (method.getName()) {
                case "headers" -> HttpHeaders.of(Map.of("Set-Cookie", List.of("a=b"), "Set-Cookie2", List.of("x"),
                    "Content-Type", List.of("application/octet-stream")), (k, v) -> true);
                case "statusCode" -> 200;
                case "body" -> NetApi.Body.decode(binary, true);
                default -> throw new AssertionError(method.getName());
            });
        pending.put(3, ctor.newInstance(owner, CompletableFuture.completedFuture(response)));
        lua.run("""
            nextHttpId = 3
            local ok, cancelled = bridge.httpCancel(3)
            assert(ok and not cancelled)
            local r = Services.HttpService.RequestAsync({Url = "mock://http", Binary = true})
            assert(r.Success and r.ByteLength == 65539 and r.Encoding == "base64")
            assert(not r.Headers["set-cookie"] and not r.Headers["set-cookie2"] and r.Headers["content-type"])
            assert(#r:ReadBytes() == 65536 and r:ReadBytes(255, 4) == string.char(254,255,0,1))
            assert(r:ReadBytes(65537) == string.char(0,1,2) and r:ReadBytes(65540) == "")
            assert(not pcall(r.ReadBytes, r, 0) and not pcall(r.ReadBytes, r, 1, 65537))
            assert(#logs == 0, logs[1])
            """);
        // Lua 5.1 cannot yield through pcall. A failed waiter must not leak its native slot.
        var abandoned = new CompletableFuture<HttpResponse<NetApi.Body>>();
        pending.put(4, ctor.newInstance(owner, abandoned));
        lua.run("nextHttpId = 4; assert(not pcall(Services.HttpService.RequestAsync, {Url = 'mock://http'}))");
        pending.put(5, ctor.newInstance(owner, abandoned));
        lua.run("nextHttpId = 5; assert(not Services.HttpService.Get('mock://http').Success)");
        abandoned.complete(response);
        lua.run("dispatch('tick')");
        check(pending.isEmpty(), "abandoned HTTP request drained");
        System.out.println("PASS HTTP cancellation, binary bytes and cookie filtering");
    }

    private static void metadata(Lua51 lua) {
        // Vanilla DataValue and codecs, no static registry access or living entity required.
        var number = EntityDataSerializer.forValueType(ByteBufCodecs.FLOAT);
        var flag = EntityDataSerializer.forValueType(ByteBufCodecs.BOOL);
        var small = EntityDataSerializer.forValueType(ByteBufCodecs.BYTE);
        var vector = EntityDataSerializer.forValueType(ByteBufCodecs.VECTOR3F);
        var rotation = EntityDataSerializer.forValueType(ByteBufCodecs.QUATERNIONF);
        var optional = EntityDataSerializer.forValueType(ByteBufCodecs.OPTIONAL_VAR_INT);
        var packet = new ClientboundSetEntityDataPacket(7, List.of(
            new DataValue<>(9, number, 15f), new DataValue<>(5, flag, true), new DataValue<>(0, small, (byte) 2),
            new DataValue<>(11, vector, new org.joml.Vector3f(1, 2, 3)),
            new DataValue<>(12, rotation, new org.joml.Quaternionf()),
            new DataValue<>(14, optional, OptionalInt.empty()), new DataValue<>(15, optional, OptionalInt.of(9))));
        long id = PacketSpy.keep(packet, false, owner, 0, 0);
        lua.push(id);
        lua.setGlobal("metadataId");
        lua.run("""
            local p = ps.GetInfo(metadataId)
            local copy = ps.Modify(p, {packedItems={Patch={{id=5,value=false},{id=9,value=8.5}}}})
            assert(ps.GetField(p, "packedItems.1.value") == 15)
            assert(ps.GetField(copy, "packedItems.1.value") == 8.5)
            assert(ps.GetField(copy, "packedItems.2.id") == 5 and ps.GetField(copy, "packedItems.2.value") == false)
            assert(ps.GetField(copy, "packedItems.3.value") == 2)
            assert(ps.GetChanges(copy).Steps[1].Fields[1].Field == "packedItems")
            local q = ps.GetField(p, "packedItems.5.value", true)
            assert(q.W == 1 and q.X == 0 and type(ps.GetField(p, "packedItems.5.value")) == "string")
            q.X, q.W = 1, 0
            local t = ps.Modify(p, {packedItems={Patch={{id=11,value=Vector3.new(2,3,4)}, {id=12,value=q}}}})
            assert(ps.GetField(t, "packedItems.4.value", true).Z == 4 and ps.GetField(t, "packedItems.5.value.x") == 1)
            assert(ps.GetField(p, "packedItems.4.value.Z") == 3 and ps.GetField(p, "packedItems.5.value.W") == 1)
            assert(not pcall(ps.GetField, t, "packedItems.4.value.W"))
            assert(t.Id ~= metadataId)
            transformId = t.Id
            local field = "packedItems.6.value"
            local empty = ps.GetField(p, field, true)
            assert(empty.Present == false and ps.GetField(p, field) == nil)
            local set = ps.Modify(p, {packedItems={Patch={{id=14,value=0},{id=15,value=empty}}}})
            assert(ps.GetField(set, field) == 0 and ps.GetField(set, "packedItems.7.value") == nil)
            local reset = ps.Modify(set, {packedItems={Patch={{id=14,value={Present=false}},{id=15,value=2147483647}}}})
            assert(ps.GetField(reset, field, true).Present == false and ps.GetField(reset, "packedItems.7.value") == 2147483647)
            assert(ps.GetField(p, field) == nil and ps.GetField(p, "packedItems.7.value") == 9)
            optionalId = reset.Id
            for _, value in ipairs({-1, 2147483648, 1.5, false, "bad", {Present=true}, {Present=false,X=0}}) do
              assert(not pcall(ps.Modify,p,{packedItems={Patch={{id=14,value=value}}}}))
            end
            for _, patch in ipairs({{}, {{id=11,value={X=1,Y=2}}}, {{id=11,value={X=1e40,Y=0,Z=1}}},
                {{id=12,value={X=1,Y=1,Z=1,W=1}}}, {{id=12,value={X=1,Y=1,Z=1}}}, {{id=1,value=4}}, {{id=255,value=0}}, {{id=9,value="txt"}},
                {{id=5}}, {{id=0,value=128}}, {{id=9,value=3},{id=9,value=5}}}) do
              assert(not pcall(ps.Modify,p,{packedItems={Patch=patch}}))
            end
            assert(not pcall(ps.Create,p.Class,{id=7,packedItems={Patch={{id=0,value=1}}}},"in"))
            local h = hooks.HookPacket("set_entity_data", function(p)
              p:Set("packedItems", {Patch={{id=0,value=3},{id=11,value={x=2,y=3,z=4}},{id=12,value=q},
                                           {id=14,value=0},{id=15,value={Present=false}}}})
            end, "in")
            metadataHook = h
            metadataJson = assert(dispatch("sync", "packet", h.Id, metadataId, false, "set_entity_data"))
            """);
        lua.getGlobal("metadataJson");
        var edited = (ClientboundSetEntityDataPacket) PacketSpy.rebuildJson(packet, lua.toString(-1));
        lua.pop(1);
        // Keep the live codec check intact. With no registry a hook must fall back to the original.
        check(PacketHooks.handleIncoming(packet, 0, 0) == packet, "offline metadata must pass through");
        check(edited.packedItems().get(0) == packet.packedItems().get(0)
            && edited.packedItems().get(2).serializer() == small
            && edited.packedItems().get(2).value().equals((byte) 3)
            && packet.packedItems().get(2).value().equals((byte) 2), "metadata serializer and order");
        var buf = io.netty.buffer.Unpooled.buffer();
        try {
            var v = edited.packedItems().get(3);
            var q = edited.packedItems().get(4);
            check(v.serializer() == vector && q.serializer() == rotation, "transform serializers");
            ByteBufCodecs.VECTOR3F.encode(buf, (org.joml.Vector3fc) v.value());
            ByteBufCodecs.QUATERNIONF.encode(buf, (org.joml.Quaternionfc) q.value());
            check(ByteBufCodecs.VECTOR3F.decode(buf).z() == 4 && ByteBufCodecs.QUATERNIONF.decode(buf).x() == 1,
                "display transform codec");
            var set = edited.packedItems().get(5);
            var cleared = edited.packedItems().get(6);
            check(set.serializer() == optional && cleared.serializer() == optional, "optional metadata serializer");
            ByteBufCodecs.OPTIONAL_VAR_INT.encode(buf, (OptionalInt) set.value());
            ByteBufCodecs.OPTIONAL_VAR_INT.encode(buf, (OptionalInt) cleared.value());
            check(buf.readUnsignedByte() == 1 && buf.readUnsignedByte() == 0 && !buf.isReadable(), "optional zero vs absent");
        } finally { buf.release(); }
        lua.run("assert(metadataHook.Count == 2); metadataHook:Unhook(); ps.ClearCapture(); assert(not ps.IsKept(metadataId) and not ps.IsKept(transformId) and not ps.IsKept(optionalId) and #logs == 0, logs[1])");
        System.out.println("PASS typed entity metadata patches, hooked copies and cleanup");
    }

    private static void chunkData(Lua51 lua) {
        var bytes = new ArrayList<Integer>();
        for (int i = 0; i < 2048; i++) bytes.add((int) (byte) i);
        ClientboundLevelChunkPacketData data = PacketSpy.rebuild(null, ClientboundLevelChunkPacketData.class,
            Map.of("buffer", bytes, "heightmaps", Map.of(), "blockEntitiesData", List.of()));
        var mask = new java.util.BitSet();
        mask.set(0);
        byte[] sky = new byte[2048];
        sky[2047] = -1;
        var light = new ClientboundLightUpdatePacketData(mask, new java.util.BitSet(), new java.util.BitSet(),
            new java.util.BitSet(), List.of(sky), List.of());
        var packet = new ClientboundLevelChunkWithLightPacket(0, 0, data, light);
        lua.push(PacketSpy.keep(packet, false, owner, 0, 0));
        lua.setGlobal("chunkId");
        lua.run("""
            local P = toolsChunk().packets
            assert(ps.GetInfo(chunkId).Name == "level_chunk_with_light", ps.GetInfo(chunkId).Name)
            local data, n = P.ReadBytes(chunkId)
            local buffer=ps.GetField(chunkId, "chunkData.buffer", true)
            buffer[1]=-1
            local changed=ps.Modify(chunkId,{chunkData={buffer=buffer}})
            assert(P.ReadBytes(changed,nil,1,1)==string.char(255) and P.ReadBytes(chunkId,nil,1,1)==string.char(0))
            local head, total = P.ReadBytes(ps.GetInfo(chunkId), "chunkData.buffer", 1, 16)
            assert(total == n and head == data:sub(1, 16))
            assert(n == 2048 and #data == n and data:byte(1) == 0 and data:byte(256) == 255)
            for i = 1, n do assert(data:byte(i) == (i - 1) % 256) end
            assert(P.ReadBytes(chunkId, nil, 512, 3) == string.char(255, 0, 1))
            assert(P.ReadBytes(chunkId, "lightData.skyUpdates.1", 2048, 8) == string.char(255))
            assert(P.ReadBytes(chunkId, nil, n+1) == "" and P.ReadBytes(chunkId, nil, 1, 0) == "")
            assert(not pcall(P.ReadBytes, chunkId, nil, 0))
            assert(not pcall(P.ReadBytes, chunkId, "x"))
            assert(not pcall(P.ReadBytes, chunkId, nil, 1, 2097153))
            assert(not pcall(P.ReadBytes, chunkId, nil, n+2))
            ps.ClearCapture()
            assert(not pcall(P.ReadBytes, chunkId))
            """);
        System.out.println("PASS chunk and light data, byte pages, signed bytes, bounds and expiry");
    }

    private static void moduleChecks() throws Exception {
        Path root = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "modules-").toAbsolutePath();
        Path lib = root.resolve("libraries"), group = lib.resolve("example"), file = group.resolve("ready.lua");
        try {
            Files.createDirectories(group);
            Files.writeString(file, "\ufeffreturn 1");
            var result = NetApi.readModule(root, "example.ready", 11);
            check(result[0].equals("return 1") && result[1].equals("libraries/example/ready.lua"), "UTF-8 BOM and module path");
            for (String alias : List.of("example/ready.lua", "example/ready/lua", "example.ready/mlua", "example\\ready\\lua"))
                check(java.util.Arrays.equals(NetApi.readModule(root, alias, 11), result), "module path alias " + alias);
            for (String name : List.of("", " ", "example..ready", "example/")) {
                try {
                    NetApi.readModule(root, name, 11);
                    throw new AssertionError("invalid module name accepted");
                } catch (IllegalArgumentException ex) { check(ex.getMessage().contains("module name"), "name error"); }
            }
            try {
                NetApi.readModule(root, "example.ready", 10);
                throw new AssertionError("module over the UTF-8 byte limit");
            } catch (IllegalArgumentException ex) { check(ex.getMessage().contains("bytes"), "module size error"); }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(group);
            Files.deleteIfExists(lib);
            Files.deleteIfExists(root);
        }
        System.out.println("PASS require module paths and bounded UTF-8 reads");
    }

    public static void main(String[] args) throws Throwable {
        BoundaryChecks.run();
        net.minecraft.SharedConstants.tryDetectVersion();
        // Static vanilla data and codecs only. No game, player, world or connection.
        var out = System.out;
        var err = System.err;
        try { net.minecraft.server.Bootstrap.bootStrap(); }
        finally { System.setOut(out); System.setErr(err); }
        try (var lua = new Lua51()) {
            setup(lua, owner);
            lua.run(Files.readString(TESTS.resolve("api.lua")));
            lua.run("""
                local a = ps.PacketReceived:Connect(function() end)
                ps.StopListening()
                assert(not ps.GetEventStats().Listening)
                local b = ps.PacketReceived:Connect(function() end)
                assert(ps.GetEventStats().Listening)
                a:Disconnect()
                assert(ps.GetEventStats().Listening)
                b:Disconnect()
                assert(not ps.GetEventStats().Listening)
                assert(bridge.eventListen("damage"))
                assert(bridge.eventListen("damage", false))
                """);
            check(!Events.owns(owner), "last event listener released");
            metadata(lua);
            PacketDataChecks.run(lua);
            chunkData(lua);
            decisions(lua);
            HookNameChecks.run(lua);
            HookNameChecks.names();
            NoFallChecks.run();
            VanillaChecks.run(lua);
            delivery(lua);
            history(lua);
            processor(lua);
            lua.run("phases={}; monitor=Services.ServerService.ConnectionChanged:Connect(function(e) phases[#phases+1]=e end)");
            var socket = new Object();
            var observer = new Thread(() -> {
                PacketHooks.connectionEvent(socket, "Phase", ConnectionProtocol.PLAY, null, 0, null);
                PacketHooks.connectionEvent(socket, "Transfer", ConnectionProtocol.PLAY, "example.invalid", 25565, null);
                PacketHooks.connectionEvent(socket, "Disconnected", ConnectionProtocol.PLAY, null, 0,
                    net.minecraft.network.chat.Component.literal("test reason"));
            });
            observer.start();
            observer.join();
            lua.run("assert(#phases==0)");
            PacketHooks.drain();
            owner.tick();
            lua.run("""
                assert(#phases == 3 and phases[1].Phase == "play" and phases[1].ConnectionId == phases[3].ConnectionId)
                assert(phases[2].Host == "example.invalid" and phases[2].Port == 25565)
                assert(phases[3].Reason == "test reason")
                """);
            lua.run("monitor:Disconnect()");
            PacketHooks.connectionEvent(socket, "Phase", ConnectionProtocol.STATUS, null, 0, null);
            PacketHooks.drain();
            owner.tick();
            lua.run("assert(#phases == 3); Services.ServerService.ConnectionChanged:Connect(function(e) phases[#phases+1]=e end)");
            PacketHooks.releaseListeners(owner);
            PacketHooks.connectionEvent(socket, "Phase", ConnectionProtocol.STATUS, null, 0, null);
            PacketHooks.drain();
            owner.tick();
            lua.run("assert(#phases == 3)");
            System.out.println("PASS connection transition notices and Clear");
            http(lua);
            HttpChecks.run();
            moduleChecks();
            lua.run(Files.readString(TESTS.resolve("recordings.lua")));
            PacketHooks.handleIncoming(CLOSE, 0, 0);
            PacketHooks.handleIncoming(HEALTH, 0, 0);
            owner.tick();
            lua.run("""
                assert(recorded and recorded.Count == 1 and recorded.Missed == 0, logs[1])
                assert(not ps.GetCaptureInfo().Recording and P.Read("timer.jsonl").Packets[1].Name == "set_health")
                assert(#logs == 0, logs[1])
                """);
            PacketSpy.releaseOwnedBy(owner);
            lua.run(Files.readString(TESTS.resolve("ui.lua")));
        }
        try (var lua = new Lua51()) {
            setup(lua, owner);
            for (String name : List.of("pathing", "macro")) {
                lua.load(Files.readString(Path.of("launcher-app/resources/imports/" + name + ".lua")));
                lua.setGlobal(name + "Chunk");
            }
            lua.run(Files.readString(TESTS.resolve("libraries.lua")));
        }
        PacketCosts.run();
        try (var lua = new Lua51()) {
            setup(lua, owner);
            new PacketFuzz().run(lua);
        }
        System.out.println("PASS Luancher packet checks");
    }
}
