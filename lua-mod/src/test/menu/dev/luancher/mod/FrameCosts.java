package dev.luancher.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import jdk.jfr.Event;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Headless CPU measurements. Same work per frame. Excludes GPU, text rasterization and resource loading. */
public final class FrameCosts {
    private static final String[] NAMES = {"200 buttons", "200 labels", "32 models"};
    private final GuiGraphicsExtractor g = new GuiGraphicsExtractor();
    private final Minecraft mc = Minecraft.getInstance();
    private final UiApi.El root = new UiApi.El(0, null, "ScreenGui");
    private final List<UiApi.El> drawn;
    private final PoseStack anchor = new PoseStack();
    private final ModelApi.Options options = new ModelApi.Options(0, 0, 0, 5, 15, 0, 1, 1, 1, 1, 1, true, true, false);
    private final Sink sink = new Sink();
    private static final int TRIANGLES = 128;
    private final float[][] data = new float[32][TRIANGLES * 3 * ModelMesh.STRIDE];

    private FrameCosts() throws Exception {
        var config = ClientConfig.class.getDeclaredField("instance");
        config.setAccessible(true);
        config.set(null, new ClientConfig());
        mc.window = new com.mojang.blaze3d.platform.Window();
        drawn = UiInputChecks.get("DRAWN");
        root.w = 1280;
        root.h = 720;
        for (int i = 0; i < 200; i++) {
            var button = new UiApi.El(i+1, null, "TextButton");
            button.parent = root;
            root.children.add(button);
            button.pxo = i % 10 * 120;
            button.pyo = i / 10 * 30;
            button.text = "Button " + i;
            var t = new Billboards.Tag(i, null);
            t.x = i % 20 - 10;
            t.y = i / 20 - 5;
            t.z = -20 - (i * 13 % 41);
            t.text = "Point " + i;
            t.bgT = 1;
            Billboards.TAGS.put(i, t);
        }
        for (float[] model : data) for (int i = 0; i < model.length; i++) model[i] = (i % 7) * .1f;
    }

    private void frame(int kind) {
        g.labels = sink.count = 0;
        switch (kind) {
            case 0 -> {
                drawn.clear();
                UiApi.drawChildren(g, mc.font, root, true);
            }
            case 1 -> Billboards.draw(g, mc, .5f, Vec3.ZERO);
            case 2 -> {
                var local = new PoseStack();
                for (float[] model : data) {
                    local.last().set(anchor.last());
                    ModelPlacement.apply(local, ModelApi.Part.Head, options, true, false, false);
                    ModelRenderer.draw(local.last(), sink, model, 0xffaaccee, 0xf000f0);
                }
            }
        }
        if (kind == 2 ? sink.count != 32 * TRIANGLES * 4 : g.labels != 200)
            throw new AssertionError("Skipped some work for " + NAMES[kind] + ", labels=" + g.labels);
    }

    private void time(int kind) {
        var times = new long[301];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            frame(kind);
            times[i] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s: median %.2f us, p95 %.2f us%n", NAMES[kind], times[150]/1000d, times[285]/1000d);
    }

    static final class Sample extends Event { int kind; }

    private void allocations() throws Exception {
        var vm = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
        if (!"false".equals(vm.getVMOption("UseTLAB").getValue())) throw new AssertionError("Need -XX:-UseTLAB");
        Path file = Files.createTempFile(Path.of("."), "allocations", ".jfr");
        int frames = 3;
        try {
            try (Recording r = new Recording()) {
                r.enable(Sample.class).withoutStackTrace();
                r.enable("jdk.ObjectAllocationOutsideTLAB").withoutStackTrace();
                r.start();
                for (int k = 0; k < NAMES.length; k++) {
                    var sample = new Sample();
                    sample.kind = k;
                    frame(k);
                    sample.begin();
                    for (int i = 0; i < frames; i++) frame(k);
                    sample.commit();
                }
                r.stop();
                r.dump(file);
            }
            Instant[] starts = new Instant[NAMES.length], ends = new Instant[NAMES.length];
            try (var events = new RecordingFile(file)) {
                while (events.hasMoreEvents()) {
                    var e = events.readEvent();
                    if (!e.getEventType().getName().equals(Sample.class.getName())) continue;
                    int k = e.getInt("kind");
                    starts[k] = e.getStartTime();
                    ends[k] = e.getEndTime();
                }
            }
            long thread = Thread.currentThread().threadId();
            for (int k = 0; k < NAMES.length; k++) {
                if (starts[k] == null) throw new AssertionError("Missing JFR sample");
                long bytes = 0, count = 0;
                Map<String,Integer> byClass = new HashMap<>();
                try (var events = new RecordingFile(file)) {
                    while (events.hasMoreEvents()) {
                        var e = events.readEvent();
                        if (!e.getEventType().getName().equals("jdk.ObjectAllocationOutsideTLAB")
                                || e.getThread().getJavaThreadId() != thread
                                || e.getStartTime().isBefore(starts[k]) || e.getStartTime().isAfter(ends[k])) continue;
                        count++;
                        bytes += e.getLong("allocationSize");
                        byClass.merge(e.getClass("objectClass").getName(), 1, Integer::sum);
                    }
                }
                System.out.printf(Locale.ROOT, "%s: %.1f objects/frame, %d bytes/frame. Top counts in %d frames %s%n",
                    NAMES[k], (double) count/frames, bytes/frames, frames, byClass.entrySet().stream()
                        .sorted(Map.Entry.<String,Integer>comparingByValue().reversed()).limit(6).toList());
            }
        } finally { Files.deleteIfExists(file); }
    }

    public static void main(String[] args) throws Exception {
        FrameCosts bench = new FrameCosts();
        for (int i = 0; i < 600; i++) for (int k = 0; k < NAMES.length; k++) bench.frame(k);
        if (args.length > 0) bench.allocations();
        else for (int k = 0; k < NAMES.length; k++) bench.time(k);
        if (!Float.isFinite(bench.g.checksum + bench.sink.sum)) throw new AssertionError("Invalid output");
    }

    private static final class Sink implements VertexConsumer {
        int count;
        float sum;
        public VertexConsumer addVertex(float x, float y, float z) { count++; sum += x + y + z; return this; }
        public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        public VertexConsumer setColor(int argb) { return this; }
        public VertexConsumer setUv(float u, float v) { sum += u + v; return this; }
        public VertexConsumer setUv1(int u, int v) { return this; }
        public VertexConsumer setUv2(int u, int v) { return this; }
        public VertexConsumer setUv3(float u, float v) { return this; }
        public VertexConsumer setNormal(float x, float y, float z) { sum += x + y + z; return this; }
        public VertexConsumer setLineWidth(float w) { return this; }
    }
}
