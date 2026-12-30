package dev.luancher.mod;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

import static dev.luancher.mod.PacketChecks.*;

/** 20 ticks/s, each with ten bundles of ten fresh packets. Set LUANCHER_PACKET_REALTIME=1 for wall-clock pacing. */
final class PacketTraffic {
    private static final int TICKS = 1200;
    private static final long PERIOD = 50_000_000L;

    private static long envelopes, maxChild;

    private static void traffic() {
        for (int i = 0; i < 10; i++) {
            long begin = System.nanoTime();
            var packets = new ArrayList<Packet<? super ClientGamePacketListener>>(10);
            for (int j = 0; j < 10; j++) packets.add(new ClientboundSetHealthPacket(15, j, 2));
            var bundle = new ClientboundBundlePacket(packets);
            check(PacketHooks.needsGameThread(bundle, "bundle"), "missing bundle routing");
            var result = (ClientboundBundlePacket) PacketHooks.handleIncoming(bundle, 0, 0);
            envelopes += System.nanoTime() - begin;
            int index = 0;
            for (var entry : result.subPackets()) {
                var child = (PacketHookApi.Incoming) entry;
                check(child.parent() > 0 && child.index() == index + 1, "missing bundle context");
                long start = System.nanoTime();
                check(PacketHooks.handleIncoming(child.packet(), child.parent(), child.index()) == packets.get(index++),
                    "observing a child changed it");
                maxChild = Math.max(maxChild, System.nanoTime() - start);
            }
            check(index == 10, "missing child");
        }
    }

    private static void memory(List<LuaScript> scripts, String label) {
        double total = 0, spy = 0;
        for (var sc : scripts) {
            var lua = sc.lua;
            lua.run("collectgarbage('collect'); testKb=collectgarbage('count')");
            lua.getGlobal("testKb");
            double kib = lua.toNumber(-1);
            if (sc == scripts.getFirst()) spy = kib;
            total += kib;
            lua.pop(1);
        }
        System.gc();
        long heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        System.out.printf(Locale.ROOT, "Memory %s: JVM %.2f MiB, Lua total %.2f MiB including spy %.2f MiB%n",
            label, heap / 1048576.0, total / 1024, spy / 1024);
    }

    private static void times(String label, long[] ns) {
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT, "%s p50 %.2f ms, p95 %.2f ms, max %.2f ms%n", label,
            ns[ns.length / 2] / 1e6, ns[ns.length * 95 / 100] / 1e6, ns[ns.length - 1] / 1e6);
    }

    // Account for Lua 5.1's independent collector. A net decrease is evidence of collection,
    // a steady count does not exclude incremental work. Sample outside the timed interval.
    private static int reclaimed(List<LuaScript> scripts, double[] last) {
        int count = 0;
        for (int i = 0; i < scripts.size(); i++) {
            var lua = scripts.get(i).lua;
            int top = lua.getTop();
            lua.getGlobal("collectgarbage");
            lua.push("count");
            lua.pCall(1, 1);
            double kib = lua.toNumber(-1);
            if (kib < last[i]) count++;
            last[i] = kib;
            lua.setTop(top);
        }
        return count;
    }

    // LUANCHER_GC_COMPARE=1 replays the old 64-tick thresholds in the fixture only.
    // Alternate policies within one JVM. Mixed callbacks allocate different amounts per state.
    private static void compare(List<LuaScript> scripts) {
        for (var sc : scripts) sc.lua.run("baseBench = measured.fn");
        for (boolean mixed : new boolean[]{false, true}) {
            for (int n = 0; n < scripts.size(); n++) {
                scripts.get(n).lua.run(!mixed ? "measured.fn = baseBench" :
                    "measured.fn = function(p) baseBench(p); local tmp={} for i=1," + n + " do tmp[i]={i,p.Id} end end");
            }
            for (int trial = 0; trial < 6; trial++) {
                boolean spread = (trial % 2 == 0) != mixed;
                for (var sc : scripts) sc.lua.run("calls = 0; collectgarbage('collect')");
                long[] samples = new long[TICKS];
                for (int i = 0; i < TICKS; i++) {
                    long start = System.nanoTime();
                    traffic();
                    for (var sc : scripts) sc.tick();
                    PacketHooks.drain();
                    samples[i] = System.nanoTime() - start;
                    if (spread && (i == 0 || i == 64)) {
                        for (int n = 0; n < scripts.size(); n++)
                            scripts.get(n).lua.run("collectgarbage('setpause'," + (i == 0 ? 200 - n * 3 : 200) + ")");
                    }
                }
                for (var sc : scripts) sc.lua.run("assert(calls == 120000 and #logs == 0, logs[1] or calls)");
                Arrays.sort(samples);
                System.out.printf(Locale.ROOT, "AB mixed=%b spread=%b median=%.2f mean=%.2f p95=%.2f p99=%.2f max=%.2f ms%n",
                    mixed, spread, samples[TICKS / 2] / 1e6, Arrays.stream(samples).average().orElseThrow() / 1e6,
                    samples[TICKS * 95 / 100] / 1e6, samples[TICKS * 99 / 100] / 1e6, samples[TICKS - 1] / 1e6);
            }
        }
        scripts.getFirst().lua.run("trafficClose()");
    }

    static void run(List<LuaScript> scripts) throws Exception {
        boolean paced = "1".equals(System.getenv("LUANCHER_PACKET_REALTIME"));
        for (var sc : scripts) sc.lua.run("calls=0");
        var spy = scripts.getFirst().lua;
        spy.run("ps.ClearCapture(); measureTraffic=true");
        spy.run(Files.readString(TESTS.resolve("ui.lua")));
        long[] idle = new long[240];
        for (int i = 0; i < idle.length; i++) {
            long begin = System.nanoTime();
            scripts.getFirst().tick();
            idle[i] = System.nanoTime() - begin;
        }
        times("Spy open, recording off (accelerated)", idle);
        check(!PacketSpy.capturing(), "opening the spy enabled recording");
        spy.run("trafficStart()");
        if ("1".equals(System.getenv("LUANCHER_GC_COMPARE"))) { compare(scripts); return; }
        // Forced collections line up the ten otherwise independent Lua collectors. Use them only
        // in the accelerated retention test, never in the representative wall-clock run.
        if (!paced) memory(scripts, "start");
        long[] full = new long[TICKS], bundles = new long[TICKS], refresh = new long[TICKS / 5];
        var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        var thread = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        var samples = new ArrayList<String>();
        double[] kib = new double[scripts.size()];
        long[] aligned = new long[TICKS], normal = new long[TICKS];
        int nAligned = 0, nNormal = 0;
        long worst = 0, refreshBytes = 0, ordinaryBytes = 0;
        String slowest = "";
        int over = 0, slow = 0, slowAligned = 0, slowWithGc = 0;
        long slowWall = 0, slowCpu = 0;
        long start = System.nanoTime();
        for (int i = 1; i <= TICKS; i++) {
            if (paced) {
                long remaining;
                while ((remaining = start + PERIOD * (i - 1) - System.nanoTime()) > 0) LockSupport.parkNanos(remaining);
            }
            envelopes = maxChild = 0;
            long gc = 0;
            for (var bean : collectors) gc -= bean.getCollectionTime();
            var before = thread.getThreadInfo(threadId);
            long cpu = thread.getCurrentThreadCpuTime(), bytes = thread.getCurrentThreadAllocatedBytes();
            long begin = System.nanoTime();
            traffic();
            long processed = System.nanoTime();
            scripts.getFirst().tick();
            long drawn = System.nanoTime();
            for (int n = 1; n < scripts.size(); n++) scripts.get(n).tick();
            PacketHooks.drain();
            long end = System.nanoTime();
            bundles[i-1] = processed - begin;
            full[i-1] = end - begin;
            long duration = end - begin;
            bytes = thread.getCurrentThreadAllocatedBytes() - bytes;
            if (i % 5 == 0) refreshBytes += bytes;
            else ordinaryBytes += bytes;
            cpu = thread.getCurrentThreadCpuTime() - cpu;
            for (var bean : collectors) gc += bean.getCollectionTime();
            var after = thread.getThreadInfo(threadId);
            int drops = reclaimed(scripts, kib);
            if (drops >= 5) aligned[nAligned++] = processed - begin;
            else normal[nNormal++] = processed - begin;
            // The first twelve overruns need not contain the longest stalls. Keep totals for all
            // two-tick stalls. Thread CPU on Windows is coarse, so compare totals, not individual ratios.
            if (duration >= 2 * PERIOD) {
                slow++;
                if (drops >= 5) slowAligned++;
                if (gc > 0) slowWithGc++;
                slowWall += duration;
                slowCpu += cpu;
            }
            if (duration > worst || duration > PERIOD) {
                String trace = String.format(Locale.ROOT,
                    "tick %d wall %.2f ms (bundles %.2f, spy %.2f, others %.2f), thread CPU %.2f ms, JVM GC %d ms, JVM allocated %.0f KiB, envelope %.2f ms, slowest child %.2f ms, Lua heaps down %d, monitor blocks %d, waits %d",
                    i, duration / 1e6, (processed - begin) / 1e6, (drawn - processed) / 1e6, (end - drawn) / 1e6,
                    cpu / 1e6, gc, bytes / 1024.0, envelopes / 1e6, maxChild / 1e6, drops,
                    after.getBlockedCount() - before.getBlockedCount(), after.getWaitedCount() - before.getWaitedCount());
                if (duration > worst) { worst = duration; slowest = trace; }
                if (duration > PERIOD) { over++; if (samples.size() < 12) samples.add(trace); }
            }
            if (i % 5 == 0) refresh[i / 5 - 1] = drawn - processed;
            if (i % 400 == 0) {
                spy.run("trafficCheck(" + (i * 110) + ")");
                if (!paced) memory(scripts, i / 20 + "s");
            }
        }
        double elapsed = (System.nanoTime() - start) / 1e9;
        for (var sc : scripts) sc.lua.run("assert(calls==120000 and #logs==0, logs[1] or calls)");
        for (var sc : scripts) sc.lua.run("assert(collectgarbage('setpause', 200) == 200)");
        scripts.getLast().lua.run("collectgarbage('setpause', 217)");
        for (int i = 0; i < 32; i++) PacketHooks.handleIncoming(HEALTH, 0, 0);
        PacketHooks.drain();
        for (var sc : scripts) {
            int expected = sc == scripts.getLast() ? 217 : 200;
            sc.lua.run("assert(collectgarbage('setpause', " + expected + ") == " + expected + "); measured:Unhook()");
            sc.lua.run("assert(collectgarbage('setpause', 200) == " + expected + ")");
        }
        System.out.println("PASS packet hooks preserve GC settings");
        // Repeat the same load with the spy still recording but no synchronous user hooks.
        long[] only = new long[240];
        for (int i = 0; i < only.length; i++) {
            long begin = System.nanoTime();
            traffic();
            scripts.getFirst().tick();
            PacketHooks.drain();
            only[i] = System.nanoTime() - begin;
        }
        times("Spy only, recording without hooks (accelerated)", only);
        spy.run("trafficCheck(" + ((TICKS + only.length) * 110 + 32) + "); trafficClose()");
        check(!PacketSpy.capturing(), "recording after close");
        memory(scripts, "after ClearCapture");
        System.out.println("Slowest " + slowest);
        System.out.printf(Locale.ROOT, "Ticks >=100 ms: %d, >=5 shrinking Lua heaps: %d, with JVM GC: %d, total wall %.2f ms, thread CPU %.2f ms%n",
            slow, slowAligned, slowWithGc, slowWall / 1e6, slowCpu / 1e6);
        samples.forEach(System.out::println);
        System.out.printf(Locale.ROOT, "JVM allocation per tick: refresh %.0f KiB, ordinary %.0f KiB%n",
            refreshBytes / (TICKS / 5.0) / 1024, ordinaryBytes / (TICKS * 0.8) / 1024);
        if (nAligned > 0) times("Bundles with >=5 shrinking Lua heaps (" + nAligned + ")", Arrays.copyOf(aligned, nAligned));
        if (nNormal > 0) times("Other bundles (" + nNormal + ")", Arrays.copyOf(normal, nNormal));
        times("Bundles and hooks", bundles);
        times("Tick with hooks and recording", full);
        times("Spy tick on refresh", refresh);
        System.out.printf(Locale.ROOT, "PASS traffic 10 scripts, 120000 children, 12000 bundles, %d ticks >50 ms, %s %.2f s%n",
            over, paced ? "paced" : "accelerated", elapsed);
    }
}
