package dev.luancher.mod;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import party.iroiro.luajava.lua51.Lua51;

import java.lang.classfile.ClassFile;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

import static dev.luancher.mod.PacketChecks.*;
import static java.lang.constant.ConstantDescs.CD_void;

/** Comparative smoke measurements, not timing assertions. No network, Minecraft instance or GUI. */
final class PacketCosts {
    private static final com.sun.management.ThreadMXBean MX =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final Packet<?> OUT = new ServerboundSetCarriedItemPacket(2);
    private final MethodHandle receive, send;
    private int forwarded;
    private final Operation<Void> forward = args -> {
        check(args[0] == CLOSE || args[0] == OUT, "forwarded packet changed");
        forwarded++;
        return null;
    };

    // Run the two compiled wrapper bodies unchanged. The in-memory test class extends Connection
    // instead of Object so the mixin's (Connection)this is valid without starting Fabric.
    private PacketCosts() throws Exception {
        var cf = ClassFile.of();
        var stream = PacketCosts.class.getResourceAsStream("mixin/ConnectionMixin.class");
        if (stream == null) throw new AssertionError("ConnectionMixin missing");
        byte[] bytes;
        try (stream) { bytes = stream.readAllBytes(); }
        var model = cf.parse(bytes);
        var connection = Connection.class.describeConstable().orElseThrow();
        var ctor = MethodTypeDesc.of(CD_void, PacketFlow.class.describeConstable().orElseThrow());
        byte[] shell = cf.build(model.thisClass().asSymbol(), c -> {
            c.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_SUPER).withSuperclass(connection);
            c.withMethodBody("<init>", ctor, ClassFile.ACC_PUBLIC,
                code -> code.aload(0).aload(1).invokespecial(connection, "<init>", ctor).return_());
            for (var m : model.methods()) {
                if (m.methodName().equalsString("luancher$client") || m.methodName().equalsString("luancher$receive")
                        || m.methodName().equalsString("luancher$send")) c.with(m);
            }
        });
        var type = new ClassLoader(PacketCosts.class.getClassLoader()) {
            Class<?> loadShell() { return defineClass(null, shell, 0, shell.length); }
        }.loadShell();
        var instance = type.getConstructor(PacketFlow.class).newInstance(PacketFlow.CLIENTBOUND);
        var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
        receive = lookup.unreflect(type.getDeclaredMethod("luancher$receive",
            Packet.class, PacketListener.class, Operation.class)).bindTo(instance);
        send = lookup.unreflect(type.getDeclaredMethod("luancher$send",
            Packet.class, ChannelFutureListener.class, boolean.class, Operation.class)).bindTo(instance);
    }

    private void pair() throws Throwable {
        // No real play listener. Run its routing check explicitly, then forward without a channel.
        check(!PacketHooks.needsGameThread(CLOSE, "container_close"), "unexpected wrapper");
        receive.invokeExact((Packet<?>) CLOSE, (PacketListener) null, forward);
        send.invokeExact(OUT, (ChannelFutureListener) null, true, forward);
    }

    private void sample(int scripts, boolean matched, int count) throws Throwable {
        long[] times = new long[5], bytes = new long[5];
        for (int pass = matched ? -2 : -5; pass < times.length; pass++) {
            forwarded = 0;
            long allocated = MX.getCurrentThreadAllocatedBytes();
            long begin = System.nanoTime();
            if (matched) {
                for (int i = 0; i < count; i++)
                    check(PacketHooks.handleIncoming(HEALTH, 0, 0) == HEALTH, "health changed");
            } else {
                for (int i = 0; i < count; i++) pair();
                check(forwarded == 2 * count, "incorrect mixin pass count");
            }
            long elapsed = System.nanoTime() - begin;
            if (pass >= 0) {
                times[pass] = elapsed;
                bytes[pass] = MX.getCurrentThreadAllocatedBytes() - allocated;
            }
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "%d scripts, %s: %.1f ns, %.1f B/op%n", scripts,
            matched ? "handleIncoming(set_health)" : "unmatched receive + send",
            times[2] / (double) count, bytes[2] / (double) count);
    }

    // Separate the cost of retaining an id, crossing the dispatcher, and reading one native field.
    static void stage(String label, Runnable task) {
        long[] times = new long[7], bytes = new long[7];
        int n = 2000;
        for (int pass = -3; pass < times.length; pass++) {
            long allocated = MX.getCurrentThreadAllocatedBytes();
            long begin = System.nanoTime();
            for (int i = 0; i < n; i++) task.run();
            long elapsed = System.nanoTime() - begin;
            if (pass >= 0) {
                times[pass] = elapsed;
                bytes[pass] = MX.getCurrentThreadAllocatedBytes() - allocated;
            }
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "1 script, %s: %.1f ns, %.1f B/op%n", label,
            times[3] / (double) n, bytes[3] / (double) n);
    }

    private static void profile(LuaScript sc) {
        stage("retain id only", () -> PacketSpy.keep(HEALTH, false, sc, 0, 0));
        sc.lua.run("saved = measured.fn; measured.Enabled = false");
        Runnable packet = () -> check(PacketHooks.handleIncoming(HEALTH, 0, 0) == HEALTH, "profile packet");
        stage("dispatch to disabled hook", packet);
        sc.lua.run("measured.Enabled = true; measured.fn = function(p) calls = calls+1 end; calls = 0");
        stage("empty hook", packet);
        sc.lua.run("assert(calls == 20000); measured.fn = saved; calls = 0");
        stage("hook with Get", packet);
        sc.lua.run("assert(calls == 20000 and #logs == 0)");
    }

    static void run() throws Throwable {
        var test = new PacketCosts();
        // Warm both operation wrappers before measuring the first (empty) configuration.
        for (int i = 0; i < 500000; i++) test.pair();
        for (int i = 0; i < 30000; i++) PacketHooks.handleIncoming(HEALTH, 0, 0);
        var scripts = new ArrayList<LuaScript>();
        try {
            for (int count : new int[]{0, 1, 10}) {
                while (scripts.size() < count) {
                    var sc = new LuaScript("cost-" + scripts.size(), null, true);
                    scripts.add(sc);
                    var state = new Lua51();
                    setup(state, sc);
                    state.run("calls=0; measured=hooks.HookPacket('set_health', function(p) if p:Get('health') == 15 then calls=calls+1 end end)");
                }
                test.sample(count, false, 100000);
                if (count == 1) for (int i = 0; i < 4000; i++) PacketHooks.handleIncoming(HEALTH, 0, 0);
                for (var s : scripts) s.lua.run("calls=0");
                test.sample(count, true, 500);
                for (var s : scripts) s.lua.run("assert(calls == 3500 and #logs == 0, calls)");
                if (count == 1) profile(scripts.getFirst());
                if (count == 10) PacketTraffic.run(scripts);
            }
        } finally {
            for (var sc : scripts) {
                PacketHookApi.releaseOwnedBy(sc);
                PacketHooks.releaseListeners(sc);
                PacketSpy.releaseOwnedBy(sc);
                if (sc.lua != null) sc.lua.close();
            }
        }
    }
}
