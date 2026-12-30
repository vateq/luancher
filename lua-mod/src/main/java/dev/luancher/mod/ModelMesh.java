package dev.luancher.mod;

import org.joml.Vector3f;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** CPU-side geometry. All parsing, validation and image decoding completes before GPU allocation. */
final class ModelMesh {
    static final int MAX_TRIANGLES = 32_768;
    static final int MAX_VERTICES = 100_000;
    static final int MAX_PIXELS = 4_194_304;
    static final int MAX_BYTES = 16 << 20;
    static final int STRIDE = 8; // xyz, uv, normal
    // Little-endian ABGR integers map directly onto the RGBA bytes of a NativeImage.
    record Image(int width, int height, int[] abgr) {}
    final List<Image> images = new ArrayList<>();
    private final java.util.BitSet translucentImages = new java.util.BitSet();

    boolean translucent(Material material, int color) {
        return color >>> 24 < 255 || (material.image >= 0 && translucentImages.get(material.image));
    }
    final Map<Material, Batch> batches = new LinkedHashMap<>();
    final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
    final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
    final Path root;
    int vertices, triangles, pixels;
    ModelRig rig;
    private int bytesLeft = MAX_BYTES;

    record Material(int image, int argb) {
        static final Material WHITE = new Material(-1, -1);

        static int channel(float f) {
            require(Float.isFinite(f), "Invalid material color");
            return Math.round(255 * Math.clamp(f, 0, 1));
        }

        static Material of(int texture, float r, float g, float b, float a) {
            return new Material(texture, channel(a) << 24 | channel(r) << 16 | channel(g) << 8 | channel(b));
        }
    }

    static final class Batch {
        float[] data = new float[STRIDE * 12];
        int size;
        ModelRig.Binding[] bindings;
        final Vector3f center = new Vector3f();

        // One reusable xyz + normal buffer per material, shared by every attachment in a render pass.
        // UVs, colors, light and the entity's pose remain independent of skinning.
        private float[] deformed;
        private ModelRig.Frame sampled;

        synchronized void discardPose() {
            sampled = null;
            deformed = null;
        }

        // Hold the batch lock through vertex submission so another pass cannot overwrite an in-use buffer.
        float[] deform(ModelRig.Frame frame) {
            assert Thread.holdsLock(this);
            if (sampled == frame) return deformed;
            if (deformed == null) deformed = new float[bindings.length * 6];
            Vector3f[] xyz = {new Vector3f(), new Vector3f(), new Vector3f()};
            Vector3f[] normals = {new Vector3f(), new Vector3f(), new Vector3f()};
            Vector3f face = new Vector3f(), tmp = new Vector3f();
            for (int base = 0; base < bindings.length; base += 3) {
                boolean flat = false, valid = true;
                for (int i = 0; i < 3; i++) {
                    bindings[base + i].transform(frame, xyz[i], normals[i], tmp);
                    flat |= normals[i].lengthSquared() == 0;
                    valid &= xyz[i].isFinite() && Math.abs(xyz[i].get(xyz[i].maxComponent())) <= 1_000_000;
                }
                if (flat && valid) {
                    face.set(xyz[1]).sub(xyz[0]).cross(tmp.set(xyz[2]).sub(xyz[0]));
                    if (face.lengthSquared() < 1e-20f) valid = false;
                    else face.normalize();
                }
                if (!valid) {
                    deformed[base * 6] = Float.NaN;
                    continue;
                }
                for (int i = 0; i < 3; i++) {
                    int index = (base + i) * 6;
                    xyz[i].get(deformed, index);
                    (normals[i].lengthSquared() == 0 ? face : normals[i]).get(deformed, index + 3);
                }
            }
            sampled = frame;
            return deformed;
        }

        void add(Vertex v, Vector3f face) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            if (v.binding != null) {
                if (bindings == null) bindings = new ModelRig.Binding[data.length / STRIDE];
                if (bindings.length <= size / STRIDE) bindings = Arrays.copyOf(bindings, data.length / STRIDE);
                bindings[size / STRIDE] = v.binding;
            }
            center.add(v.point);
            data[size++] = v.point.x;
            data[size++] = v.point.y;
            data[size++] = v.point.z;
            data[size++] = v.u;
            data[size++] = v.v;
            var normal = v.normal == null ? face : v.normal;
            data[size++] = normal.x;
            data[size++] = normal.y;
            data[size++] = normal.z;
        }
    }

    record Vertex(Vector3f point, float u, float v, Vector3f normal, ModelRig.Binding binding) {
        Vertex(Vector3f point, float u, float v, Vector3f normal) { this(point, u, v, normal, null); }
        Vertex {
            require(point.isFinite() && Math.abs(point.get(point.maxComponent())) <= 1_000_000, "Invalid vertex position");
            require(Float.isFinite(u) && Float.isFinite(v), "Invalid texture coordinates");
            if (normal != null) {
                require(Float.isFinite(normal.lengthSquared()), "Invalid vertex normal");
                normal = normal.lengthSquared() < 1e-20f ? null : new Vector3f(normal).normalize();
            }
        }
    }

    ModelMesh(Path root) { this.root = root; }

    static ModelMesh load(Path workspace, String path) throws IOException {
        // Check real paths too. A link or Windows junction inside workspace must not redirect a read outside it.
        Path base = workspace.toAbsolutePath().normalize();
        Path root = base.toRealPath();
        require(root.equals(base.getParent().toRealPath().resolve(base.getFileName())),
            "scripts/workspace must not be a link outside scripts");
        ModelMesh mesh = new ModelMesh(root);
        Path file = mesh.resolve(root, path);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".obj")) new ObjReader(mesh).read(file);
        else if (name.endsWith(".glb")) new GlbReader(mesh).read(mesh.read(file));
        else throw new IllegalArgumentException("Expected an .obj or .glb file in scripts/workspace");
        require(mesh.triangles > 0, "No triangles in this model");
        for (Batch batch : mesh.batches.values()) {
            batch.center.div(batch.size / STRIDE);
            batch.data = Arrays.copyOf(batch.data, batch.size);
            if (batch.bindings != null) batch.bindings = Arrays.copyOf(batch.bindings, batch.size / STRIDE);
        }
        return mesh;
    }

    Path resolve(Path dir, String path) throws IOException {
        String relative = path.replace('\\', '/');
        require(!relative.isBlank() && !relative.startsWith("/") && !relative.contains(":"),
            "Expected a relative path inside scripts/workspace");
        Path file = dir.resolve(relative).normalize();
        require(file.startsWith(root), "Path leaves scripts/workspace");
        file = file.toRealPath();
        require(file.startsWith(root) && Files.isRegularFile(file), "Expected a file inside scripts/workspace");
        return file;
    }

    byte[] read(Path file) throws IOException {
        checkCancelled();
        require(Files.size(file) <= bytesLeft, "Model and related files exceed 16 MiB");
        try (var in = Files.newInputStream(file)) {
            byte[] data = in.readNBytes(bytesLeft + 1);
            bytesLeft -= data.length;
            require(bytesLeft >= 0, "Model and related files exceed 16 MiB");
            return data;
        }
    }

    int image(byte[] bytes, boolean jpeg) throws IOException { return image(bytes, jpeg, -1); }

    // -1 preserves continuous alpha, 0 forces opaque, 1..256 applies a binary glTF mask.
    int image(byte[] bytes, boolean jpeg, int threshold) throws IOException {
        require(images.size() < 16, "Too many textures (limit 16 including alpha variants)");
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            ImageReader reader = ImageIO.getImageReadersByFormatName(jpeg ? "jpeg" : "png").next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                require(w > 0 && h > 0 && w <= 2048 && h <= 2048 && w * h <= MAX_PIXELS - pixels,
                    "Texture too large (2048 x 2048 per image, 4194304 pixels per model)");
                pixels += w * h;
                checkCancelled();
                var decoded = reader.read(0);
                checkCancelled();
                int[] abgr = decoded.getRGB(0, 0, w, h, null, 0, w);
                for (int i = 0; i < abgr.length; i++) {
                    int c = abgr[i];
                    int alpha = c >>> 24;
                    if (threshold >= 0) alpha = alpha >= threshold ? 255 : 0;
                    else if (alpha != 0 && alpha != 255) translucentImages.set(images.size());
                    abgr[i] = (alpha << 24) | (c & 0x0000FF00) | ((c & 255) << 16) | ((c >>> 16) & 255);
                }
                images.add(new Image(w, h, abgr));
                return images.size() - 1;
            } finally {
                reader.dispose();
            }
        }
    }

    void countVertices(int count) {
        require(count > 0 && count <= MAX_VERTICES - vertices, "Invalid vertex count (limit 100000)");
        vertices += count;
    }

    void triangle(Material material, Vertex a, Vertex b, Vertex c) {
        if ((triangles & 1023) == 0) checkCancelled();
        require(++triangles <= MAX_TRIANGLES, "Too many triangles (limit 32768)");
        Batch batch = batches.computeIfAbsent(material, key -> new Batch());
        require(batches.size() <= 128, "Too many materials (limit 128)");
        Vector3f face = null;
        if (a.normal == null || b.normal == null || c.normal == null) {
            face = new Vector3f(b.point).sub(a.point).cross(new Vector3f(c.point).sub(a.point));
            if (face.lengthSquared() < 1e-20f) face.set(0, 1, 0);
            else face.normalize();
        }
        min.min(a.point).min(b.point).min(c.point);
        max.max(a.point).max(b.point).max(c.point);
        batch.add(a, face);
        batch.add(b, face);
        batch.add(c, face);
    }

    static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Model import cancelled");
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
