package dev.luancher.mod;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.ModelMesh.require;

/** Immutable glTF scene data. The importer discards the JSON tree and binary buffer before publishing this rig. */
final class ModelRig {
    record Node(int parent, Matrix4f matrix, Vector3f translation, Quaternionf rotation, Vector3f scale) {}
    record Joint(int node, Matrix4f inverseBind) {}
    enum Property { translation, rotation, scale }
    enum Curve { STEP, LINEAR, CUBICSPLINE }

    record Track(int node, Property property, Curve curve, float[] times, float[] values) {
        void sample(float time, Frame frame) {
            int width = property == Property.rotation ? 4 : 3;
            int k = Arrays.binarySearch(times, time);
            if (k < 0) k = Math.max(0, -k - 2);
            int next = Math.min(times.length - 1, k + 1);
            float duration = times[next] - times[k];
            float t = duration == 0 ? 0 : Math.clamp((time - times[k]) / duration, 0, 1);
            int i = curve == Curve.CUBICSPLINE ? (3 * k + 1) * width : k * width;
            int j = curve == Curve.CUBICSPLINE ? (3 * next + 1) * width : next * width;
            if (property == Property.rotation && curve == Curve.LINEAR) {
                Quaternionf q = quaternion(i);
                frame.rotations[node] = q.slerp(quaternion(j), t).normalize();
                return;
            }
            float[] result = frame.scratch;
            for (int c = 0; c < width; c++) {
                float a = values[i + c], b = values[j + c];
                result[c] = switch (curve) {
                    case STEP -> a;
                    case LINEAR -> a + t * (b - a);
                    // glTF Hermite tangents are derivatives per second, not per key.
                    case CUBICSPLINE -> a + (b - a) * t * t * (3 - 2 * t)
                        + duration * t * (1 - t) * ((1 - t) * values[i + width + c] - t * values[j - width + c]);
                };
            }
            switch (property) {
                case translation -> frame.translations[node] = new Vector3f(result);
                case scale -> frame.scales[node] = new Vector3f(result);
                case rotation -> {
                    var q = new Quaternionf(result[0], result[1], result[2], result[3]);
                    frame.rotations[node] = q.lengthSquared() < 1e-12f ? quaternion(i) : q.normalize();
                }
            }
        }

        private Quaternionf quaternion(int offset) {
            return new Quaternionf(values[offset], values[offset + 1], values[offset + 2], values[offset + 3]).normalize();
        }
    }

    record Clip(String name, float duration, List<Track> tracks) {}

    /** A node matrix per reachable scene node, followed by joint * inverseBind matrices for each skin. */
    static final class Frame {
        final Matrix4f[] transforms;
        final Matrix3f[] normals;
        private final Vector3f[] translations, scales;
        private final Quaternionf[] rotations;
        private final float[] scratch = new float[4];

        Frame(ModelRig rig, Clip clip, float time) {
            int count = rig.nodes.length;
            transforms = new Matrix4f[count + rig.joints.length];
            normals = new Matrix3f[transforms.length];
            translations = new Vector3f[count];
            rotations = new Quaternionf[count];
            scales = new Vector3f[count];
            if (clip != null) for (Track track : clip.tracks) track.sample(time, this);
            for (int id : rig.order) {
                var node = rig.nodes[id];
                Matrix4f matrix = node.parent < 0 ? new Matrix4f() : new Matrix4f(transforms[node.parent]);
                if (node.matrix != null) matrix.mul(node.matrix);
                else {
                    matrix.translate(translations[id] == null ? node.translation : translations[id]);
                    matrix.rotate(rotations[id] == null ? node.rotation : rotations[id]);
                    matrix.scale(scales[id] == null ? node.scale : scales[id]);
                }
                put(id, matrix);
            }
            for (int i = 0; i < rig.joints.length; i++) {
                Joint joint = rig.joints[i];
                put(count + i, transforms[joint.node].mul(joint.inverseBind, new Matrix4f()));
            }
        }

        private void put(int id, Matrix4f matrix) {
            require(matrix.isFinite(), "Non-finite GLB scene transform");
            transforms[id] = matrix;
            Matrix3f normal = matrix.normal(new Matrix3f());
            normals[id] = normal.isFinite() ? normal : new Matrix3f();
        }
    }

    /** Source coordinates are kept only for animated meshes. One binding can serve many indexed triangles. */
    record Binding(Vector3f point, Vector3f normal, int node, int[] joints, float[] weights) {
        void transform(Frame frame, Vector3f p, Vector3f n, Vector3f tmp) {
            if (joints == null) {
                frame.transforms[node].transformPosition(point, p);
                if (normal != null) frame.normals[node].transform(normal, n);
                else n.zero();
            } else {
                p.zero();
                n.zero();
                for (int i = 0; i < weights.length; i++) {
                    if (weights[i] == 0) continue;
                    int joint = joints[i];
                    p.fma(weights[i], frame.transforms[joint].transformPosition(point, tmp));
                    if (normal != null) n.fma(weights[i], frame.normals[joint].transform(normal, tmp));
                }
            }
            if (!Float.isFinite(n.lengthSquared()) || n.lengthSquared() < 1e-20f) n.zero();
            else n.normalize();
        }
    }

    final Node[] nodes;
    final int[] order;
    final Joint[] joints;
    final List<Clip> clips;

    ModelRig(Node[] nodes, int[] order, Joint[] joints, List<Clip> clips) {
        this.nodes = nodes;
        this.order = order;
        this.joints = joints;
        this.clips = List.copyOf(clips);
    }

    List<Map<String, Object>> animations() {
        return clips.stream().map(c -> Map.<String, Object>of("Name", c.name, "Duration", c.duration)).toList();
    }

    /** One clock per loaded model. Reuse its sampled pose for every visible attachment in the same frame. */
    static final class Player {
        private Clip clip;
        private boolean loop;
        private float speed = 1;
        private double position;
        private long start;
        private long sampledAt;
        private Frame frame;
        private boolean notified;

        void play(Clip clip, boolean loop, float speed, long now) {
            validate(speed);
            this.clip = clip;
            notified = false;
            this.loop = loop;
            this.speed = speed;
            position = 0;
            start = now;
            frame = null;
        }

        private static void validate(float speed) {
            require(speed >= 0 && speed <= 16, "Animation speed must be from 0 to 16");
        }

        void speed(float speed, long now) {
            require(clip != null, "Play a model animation first");
            validate(speed);
            position = time(now);
            start = now;
            this.speed = speed;
            frame = null;
        }

        double time(long now) {
            double elapsed = position + Math.max(0, now - start) * 1e-9 * speed;
            if (clip.duration == 0) return 0;
            return loop ? elapsed % clip.duration : Math.min(elapsed, clip.duration);
        }

        private boolean done(double local) {
            return clip.duration == 0 || (!loop && local >= clip.duration);
        }

        Map<String, Object> progress(long now) {
            if (clip == null) return null;
            double local = time(now);
            boolean finished = done(local);
            return Map.of("Name", clip.name, "Time", local, "Duration", clip.duration,
                "Progress", finished ? 1d : local / clip.duration, "Loop", loop,
                "Speed", finished ? 0f : speed, "Playing", !finished && speed > 0, "Finished", finished);
        }

        // Completion follows the playback clock, even if the entity is off screen or temporarily absent.
        String takeEnd(long now) {
            if (clip == null || notified || !done(time(now))) return null;
            notified = true;
            return clip.name;
        }

        Frame sample(ModelRig rig, long now) {
            if (clip == null) return null;
            if (frame != null && (speed == 0 || sampledAt == now)) return frame;
            double local = time(now);
            try {
                frame = new Frame(rig, clip, (float) local);
                sampledAt = now;
                if (done(local)) {
                    position = local;
                    speed = 0;
                }
                return frame;
            } catch (IllegalArgumentException ex) {
                // Invalid transforms can result from extreme products of otherwise valid scales.
                stop();
                throw ex;
            }
        }

        void stop() { clip = null; frame = null; }
    }
}
