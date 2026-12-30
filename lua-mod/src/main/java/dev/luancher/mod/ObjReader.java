package dev.luancher.mod;

import org.joml.Vector2f;
import org.joml.Vector3f;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static dev.luancher.mod.ModelMesh.*;

final class ObjReader {
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private final ModelMesh mesh;
    private final List<Vector3f> points = new ArrayList<>(), normals = new ArrayList<>();
    private final List<Vector2f> uvs = new ArrayList<>();
    private final Map<String, Paint> paints = new HashMap<>();
    private final Map<Path, Integer> textures = new HashMap<>();
    private Paint paint = new Paint();
    private Material current = Material.WHITE;
    private int libraries;
    private int polygonBudget = 8_000_000;

    private static final class Paint {
        float r = 1, g = 1, b = 1, a = 1;
        int texture = -1;
        Material material() { return Material.of(texture, r, g, b, a); }
    }

    ObjReader(ModelMesh mesh) { this.mesh = mesh; }

    void read(Path file) throws IOException { lines(file, false); }

    private void lines(Path file, boolean mtl) throws IOException {
        int number = 0;
        try (var reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(mesh.read(file)),
                StandardCharsets.UTF_8.newDecoder()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                number++;
                if ((number & 255) == 0) checkCancelled();
                require(line.length() <= 65536, "Line too long");
                if (number == 1 && line.startsWith("\uFEFF")) line = line.substring(1);
                int comment = line.indexOf('#');
                if (comment >= 0) line = line.substring(0, comment);
                String[] fields = SPACE.split(line.trim(), 2);
                if (fields.length == 1) continue;
                String value = fields[1];
                if (mtl) material(file, fields[0], value);
                else geometry(file, fields[0], value);
            }
        } catch (IOException | RuntimeException e) {
            String reason = e instanceof IndexOutOfBoundsException ? "Missing coordinate or invalid index" : e.getMessage();
            throw new IllegalArgumentException(file.getFileName() + ":" + number + ": " + reason, e);
        }
    }

    private void geometry(Path file, String key, String value) throws IOException {
        switch (key) {
            case "v" -> {
                mesh.countVertices(1);
                points.add(vector(value));
            }
            case "vt" -> {
                require(uvs.size() < MAX_VERTICES, "Too many texture coordinates");
                String[] t = SPACE.split(value, 3);
                uvs.add(new Vector2f(number(t[0]), 1 - number(t[1])));
            }
            case "vn" -> {
                require(normals.size() < MAX_VERTICES, "Too many normals");
                normals.add(vector(value));
            }
            case "f" -> {
                String[] refs = SPACE.split(value);
                require(refs.length >= 3, "A face needs at least three vertices");
                require(refs.length - 2 <= MAX_TRIANGLES - mesh.triangles, "Too many triangles (limit 32768)");
                if (refs.length == 3) mesh.triangle(current, vertex(refs[0]), vertex(refs[1]), vertex(refs[2]));
                else polygon(refs);
            }
            case "mtllib" -> {
                require(++libraries <= 16, "Too many material libraries");
                String path = unquote(value);
                require(path.toLowerCase(Locale.ROOT).endsWith(".mtl"), "Expected an .mtl material library");
                lines(mesh.resolve(file.getParent(), path), true);
            }
            case "usemtl" -> {
                Paint p = paints.get(value);
                current = p == null ? Material.WHITE : p.material();
            }
        }
    }

    private record Corner(Vertex vertex, double x, double y) {}

    private static double turn(Corner a, Corner b, Corner c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    /** Project onto the dominant plane. Clip only ears that contain no remaining corner, preserving winding and UVs. */
    private void polygon(String[] refs) {
        Vertex[] points = new Vertex[refs.length];
        for (int i = 0; i < points.length; i++) points[i] = vertex(refs[i]);
        int count = points.length;
        if (points[0].point().equals(points[count - 1].point())) count--;
        double[] area = new double[3];
        for (int i = 0; i < count; i++) {
            Vector3f a = points[i].point(), b = points[(i + 1) % count].point();
            for (int axis = 0; axis < 3; axis++) {
                int u = (axis + 1) % 3, v = (axis + 2) % 3;
                area[axis] += (double) a.get(u) * b.get(v) - (double) a.get(v) * b.get(u);
            }
        }
        int axis = Math.abs(area[0]) > Math.abs(area[1]) ? 0 : 1;
        if (Math.abs(area[2]) > Math.abs(area[axis])) axis = 2;
        double sign = Math.signum(area[axis]);
        require(sign != 0, "Degenerate or self-intersecting OBJ polygon");
        List<Corner> poly = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            var p = points[i].point();
            poly.add(new Corner(points[i], p.get((axis + 1) % 3), p.get((axis + 2) % 3)));
        }
        boolean convex = true;
        for (int i = 0; i < count; i++) {
            if (sign * turn(poly.get(i), poly.get((i + 1) % count), poly.get((i + 2) % count)) < 0) {
                convex = false;
                break;
            }
        }
        if (convex) {
            for (int i = 2; i < count; i++) mesh.triangle(current, points[0], points[i - 1], points[i]);
            return;
        }
        int index = 0, rejected = 0;
        while (poly.size() > 3) {
            int n = poly.size();
            int left = (index + n - 1) % n, right = (index + 1) % n;
            Corner a = poly.get(left), b = poly.get(index), c = poly.get(right);
            boolean ear = sign * turn(a, b, c) > 0;
            require(--polygonBudget >= 0, "OBJ polygon too complex. Triangulate before export");
            if (ear) for (int k = 0; k < n; k++) {
                if (k == index || k == left || k == right) continue;
                if ((polygonBudget & 4095) == 0) checkCancelled();
                require(--polygonBudget >= 0, "OBJ polygon too complex. Triangulate before export");
                var p = poly.get(k);
                if (sign * turn(a, b, p) >= 0 && sign * turn(b, c, p) >= 0 && sign * turn(c, a, p) >= 0) {
                    ear = false;
                    break;
                }
            }
            if (ear) {
                mesh.triangle(current, a.vertex, b.vertex, c.vertex);
                poly.remove(index);
                rejected = 0;
                index %= poly.size();
            } else {
                index = right;
                require(++rejected < n, "Cannot triangulate OBJ polygon. Check for intersecting edges");
            }
        }
        mesh.triangle(current, poly.get(0).vertex, poly.get(1).vertex, poly.get(2).vertex);
    }

    private void material(Path file, String key, String value) throws IOException {
        switch (key) {
            case "newmtl" -> {
                require(paints.size() < 128, "Too many materials (limit 128)");
                paint = new Paint();
                paints.put(value, paint);
            }
            case "Kd" -> {
                Vector3f color = vector(value);
                paint.r = color.x;
                paint.g = color.y;
                paint.b = color.z;
            }
            case "d" -> paint.a = number(value);
            case "Tr" -> paint.a = 1 - number(value);
            case "map_Kd" -> {
                String path = unquote(value);
                require(path.toLowerCase(Locale.ROOT).endsWith(".png"), "Expected a PNG in map_Kd");
                Path texture = mesh.resolve(file.getParent(), path);
                Integer index = textures.get(texture);
                if (index == null) {
                    index = mesh.image(mesh.read(texture), false);
                    textures.put(texture, index);
                }
                paint.texture = index;
            }
        }
    }

    private static String unquote(String path) {
        return path.length() > 1 && path.startsWith("\"") && path.endsWith("\"") ? path.substring(1, path.length() - 1) : path;
    }

    private static float number(String text) {
        require(text.length() <= 64, "Number too long");
        float f = Float.parseFloat(text);
        require(Float.isFinite(f), "Invalid coordinate");
        return f;
    }

    private static Vector3f vector(String value) {
        String[] parts = SPACE.split(value, 4);
        return new Vector3f(number(parts[0]), number(parts[1]), number(parts[2]));
    }

    private static int index(String text, int size) {
        int i = Integer.parseInt(text);
        require(i != 0 && i <= size && i >= -size, "OBJ index out of range: " + i);
        return i > 0 ? i - 1 : size + i;
    }

    private Vertex vertex(String ref) {
        String[] parts = ref.split("/", -1);
        require(parts.length <= 3, "Invalid face reference");
        Vector3f p = points.get(index(parts[0], points.size()));
        Vector2f uv = parts.length > 1 && !parts[1].isEmpty() ? uvs.get(index(parts[1], uvs.size())) : null;
        Vector3f normal = parts.length > 2 && !parts[2].isEmpty() ? normals.get(index(parts[2], normals.size())) : null;
        return new Vertex(p, uv == null ? 0 : uv.x, uv == null ? 0 : uv.y, normal);
    }
}
