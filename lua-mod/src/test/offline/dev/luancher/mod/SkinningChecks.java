package dev.luancher.mod;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Actual CPU skinning kernel, excluding GPU submission. Wall time is diagnostic, never a CI threshold. */
final class SkinningChecks {
    static void run() {
        int count = 64;
        var nodes = new ModelRig.Node[count];
        var joints = new ModelRig.Joint[count];
        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = i;
            nodes[i] = new ModelRig.Node(i == 0 ? -1 : (i - 1) / 2, null,
                new Vector3f(), new Quaternionf(), new Vector3f(1));
            joints[i] = new ModelRig.Joint(i, new Matrix4f());
        }
        var track = new ModelRig.Track(0, ModelRig.Property.translation, ModelRig.Curve.LINEAR,
            new float[]{0, 1}, new float[]{0, 0, 0, 1, 0, 0});
        var clip = new ModelRig.Clip("motion", 1, List.of(track));
        var rig = new ModelRig(nodes, order, joints, List.of(clip));
        var player = new ModelRig.Player();
        player.play(clip, true, 1, 0);
        var batch = new ModelMesh.Batch();
        batch.bindings = new ModelRig.Binding[3 * ModelMesh.MAX_TRIANGLES];
        for (int i = 0; i < batch.bindings.length; i++) {
            int offset = count + (i % (count - 3));
            batch.bindings[i] = new ModelRig.Binding(new Vector3f(i % 2, i % 3, 0), new Vector3f(0, 0, 1), 0,
                new int[]{offset, offset + 1, offset + 2, offset + 3}, new float[]{0.4f, 0.3f, 0.2f, 0.1f});
        }
        synchronized (batch) {
            var first = player.sample(rig, 0);
            float[] data = batch.deform(first);
            data[0] = 123;
            if (batch.deform(player.sample(rig, 0))[0] != 123) throw new AssertionError("Reskinned the same frame");
            if (data != batch.deform(player.sample(rig, 500_000_000L)) || Math.abs(data[0] - 0.5f) > 0.00001f)
                throw new AssertionError("Did not refresh and reuse the pose buffer");
            long[] one = new long[31], extra = new long[31];
            for (int i = -16; i < one.length; i++) {
                long time = (long) (i + 17) * 16_000_000L;
                long start = System.nanoTime();
                float[] result = batch.deform(player.sample(rig, time));
                long split = System.nanoTime();
                for (int j = 0; j < 3; j++) if (result != batch.deform(player.sample(rig, time)))
                    throw new AssertionError("Attachment did not share deformation");
                long end = System.nanoTime();
                if (Math.abs(result[0] - time * 1e-9) > 0.00001) throw new AssertionError("Stale pose");
                if (i >= 0) {
                    one[i] = split - start;
                    extra[i] = end - split;
                }
            }
            Arrays.sort(one);
            Arrays.sort(extra);
            System.out.printf(Locale.ROOT, "Skinning: %,d triangles, 4 weights, 64 joints, 31 frames. "
                + "Median %.3f ms, p95 %.3f ms, 3 more lookups %.3f us, buffer %,d bytes%n",
                batch.bindings.length / 3, one[15] / 1e6, one[29] / 1e6, extra[15] / 1e3, data.length * Float.BYTES);
            batch.discardPose();
            if (data == batch.deform(first)) throw new AssertionError("Stopped pose retained");
        }
    }
}
