package dev.luancher.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.luancher.mod.ModelMesh.*;

/** Animated glTF 2.0 scenes in binary containers. Only embedded resources are read. */
final class GlbReader {
    private final ModelMesh mesh;
    private record TextureKey(int image, int threshold) {}
    private final Map<TextureKey, Integer> images = new HashMap<>();
    private final Set<Integer> visited = new HashSet<>();
    private JsonObject doc;
    private ByteBuffer bin;
    private int primitiveCount;
    private ModelRig.Node[] nodes;
    private final List<Integer> order = new ArrayList<>();
    private final List<ModelRig.Joint> joints = new ArrayList<>();
    private final Map<Integer, int[]> skins = new HashMap<>();
    private int keys, channels;

    GlbReader(ModelMesh mesh) { this.mesh = mesh; }

    void read(byte[] file) throws IOException {
        ByteBuffer data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        require(data.remaining() >= 20 && data.getInt() == 0x46546C67 && data.getInt() == 2, "Expected a GLB 2.0 header");
        require(data.getInt() == file.length, "GLB length does not match the file");
        int jsonBytes = data.getInt();
        require(data.getInt() == 0x4E4F534A && jsonBytes > 0 && jsonBytes <= 1 << 20 && jsonBytes % 4 == 0
            && jsonBytes <= data.remaining(), "Invalid GLB JSON chunk (limit 1 MiB)");
        String json = StandardCharsets.UTF_8.newDecoder().decode(data.slice(data.position(), jsonBytes)).toString();
        data.position(data.position() + jsonBytes);
        // Keep heavily nested or huge arrays from expanding into an unbounded JSON tree.
        checkJson(json);
        var reader = new com.google.gson.stream.JsonReader(new java.io.StringReader(json));
        reader.setStrictness(com.google.gson.Strictness.STRICT);
        checkCancelled();
        JsonElement parsed = JsonParser.parseReader(reader);
        checkCancelled();
        require(parsed.isJsonObject() && reader.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT, "Expected a GLB JSON object");
        doc = parsed.getAsJsonObject();
        require(doc.has("asset") && doc.get("asset").isJsonObject() && doc.getAsJsonObject("asset").has("version")
            && "2.0".equals(doc.getAsJsonObject("asset").get("version").getAsString()), "Expected glTF version 2.0");
        require(array("extensionsRequired").isEmpty(), "This GLB needs unsupported extensions. Export an uncompressed GLB");
        require(data.remaining() >= 8, "Missing GLB binary chunk");
        int length = data.getInt();
        require(data.getInt() == 0x004E4942 && length > 0 && length % 4 == 0 && length <= data.remaining(), "Invalid GLB binary chunk");
        JsonObject buffer = object("buffers", 0);
        int size = integer(buffer, "byteLength");
        require(array("buffers").size() == 1 && !buffer.has("uri") && size > 0 && size <= length && length - size <= 3,
            "Expected one embedded GLB buffer");
        bin = data.slice(data.position(), size).order(ByteOrder.LITTLE_ENDIAN);

        JsonArray nodes = array("nodes");
        require(nodes.size() <= 4096, "Too many GLB nodes (limit 4096)");
        this.nodes = new ModelRig.Node[nodes.size()];
        if (!array("scenes").isEmpty()) {
            JsonObject scene = object("scenes", integer(doc, "scene", 0));
            if (scene.has("nodes")) for (var root : scene.getAsJsonArray("nodes")) node(index(root), -1, 0);
        } else if (!nodes.isEmpty()) {
            Set<Integer> children = new HashSet<>();
            for (var entry : nodes) {
                JsonArray list = entry.getAsJsonObject().getAsJsonArray("children");
                if (list != null) for (var i : list) children.add(index(i));
            }
            for (int i = 0; i < nodes.size(); i++) if (!children.contains(i)) node(i, -1, 0);
            require(visited.size() == nodes.size(), "Cycle in GLB node hierarchy");
        } else {
            this.nodes = new ModelRig.Node[]{new ModelRig.Node(-1, new Matrix4f(), null, null, null)};
            order.add(0);
        }
        if (!nodes.isEmpty()) for (int id : order) {
            var n = object("nodes", id);
            if (n.has("skin") && n.has("mesh")) skins.computeIfAbsent(integer(n, "skin"), this::skin);
        }
        List<ModelRig.Clip> clips = animations();
        ModelRig rig = new ModelRig(this.nodes, order.stream().mapToInt(Integer::intValue).toArray(),
            joints.toArray(ModelRig.Joint[]::new), clips);
        var bind = new ModelRig.Frame(rig, null, 0);
        if (!clips.isEmpty()) mesh.rig = rig;
        if (nodes.isEmpty()) {
            for (int i = 0; i < array("meshes").size(); i++) geometry(i, bind, 0, null);
        } else for (int id : order) {
            var n = object("nodes", id);
            if (n.has("mesh")) geometry(integer(n, "mesh"), bind, id,
                n.has("skin") ? skins.get(integer(n, "skin")) : null);
        }
    }

    private static void checkJson(String json) {
        int depth = 0, tokens = 0;
        boolean quoted = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (quoted && c == '\\') { i++; continue; }
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == '{' || c == '[') {
                require(++depth <= 64, "GLB JSON is nested too deeply");
                tokens++;
            } else if (c == '}' || c == ']') depth--;
            else if (c == ',' || c == ':') tokens++;
            require(tokens <= 100_000, "GLB JSON is too complex");
        }
        require(depth == 0 && !quoted, "Truncated GLB JSON");
    }

    private JsonArray array(String key) {
        return doc.has(key) ? doc.getAsJsonArray(key) : new JsonArray();
    }

    private JsonObject object(String key, int index) {
        JsonArray list = array(key);
        require(index >= 0 && index < list.size(), "Invalid GLB " + key + " index");
        return list.get(index).getAsJsonObject();
    }

    private static int index(JsonElement e) {
        require(e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber(), "Expected an integer in GLB");
        int value = Integer.parseInt(e.getAsString());
        require(value >= 0, "Negative GLB index, size or offset");
        return value;
    }

    private static int integer(JsonObject o, String key) {
        require(o.has(key), "Missing GLB field " + key);
        return index(o.get(key));
    }

    private static int integer(JsonObject o, String key, int fallback) {
        return o.has(key) ? integer(o, key) : fallback;
    }

    private static float[] values(JsonObject o, String key, int length) {
        JsonArray data = o.getAsJsonArray(key);
        require(data.size() == length, "Invalid GLB " + key);
        float[] v = new float[length];
        for (int i = 0; i < length; i++) {
            require(data.get(i).isJsonPrimitive() && data.get(i).getAsJsonPrimitive().isNumber(),
                "Expected numeric values in GLB " + key);
            v[i] = data.get(i).getAsFloat();
            require(Float.isFinite(v[i]), "Non-finite GLB " + key);
        }
        return v;
    }

    private void node(int id, int parent, int depth) {
        require(depth <= 64 && visited.add(id), "Repeated node or excessive depth in GLB scene");
        JsonObject node = object("nodes", id);
        Matrix4f matrix = null;
        Vector3f translation = new Vector3f(), scale = new Vector3f(1);
        Quaternionf rotation = new Quaternionf();
        if (node.has("matrix")) {
            matrix = new Matrix4f().set(values(node, "matrix", 16));
            require(matrix.isAffine(), "Expected an affine GLB matrix");
        } else {
            if (node.has("translation")) translation.set(values(node, "translation", 3));
            if (node.has("rotation")) {
                float[] q = values(node, "rotation", 4);
                rotation.set(q[0], q[1], q[2], q[3]);
                require(Math.abs(rotation.lengthSquared() - 1) < 0.01f, "Invalid GLB quaternion");
                rotation.normalize();
            }
            if (node.has("scale")) scale.set(values(node, "scale", 3));
        }
        nodes[id] = new ModelRig.Node(parent, matrix, translation, rotation, scale);
        order.add(id);
        if (node.has("children")) for (var child : node.getAsJsonArray("children")) node(index(child), id, depth + 1);
    }

    private int[] skin(int id) {
        var skin = object("skins", id);
        JsonArray list = skin.getAsJsonArray("joints");
        require(list != null && !list.isEmpty() && list.size() <= 256 && joints.size() + list.size() <= 1024,
            "Expected 1-256 joints per GLB skin and at most 1024 total");
        Access bind = skin.has("inverseBindMatrices") ? access(integer(skin, "inverseBindMatrices"), "MAT4", 16) : null;
        require(bind == null || bind.count >= list.size(), "Missing GLB inverse bind matrices");
        int[] palette = new int[list.size()];
        Set<Integer> unique = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            int node = index(list.get(i));
            require(visited.contains(node) && unique.add(node), "Missing or duplicate joint in GLB scene");
            Matrix4f inverse = new Matrix4f();
            if (bind != null) {
                float[] data = new float[16];
                for (int j = 0; j < data.length; j++) data[j] = bind.component(i, j);
                inverse.set(data);
                require(inverse.isFinite() && inverse.isAffine(), "Invalid GLB inverse bind matrix");
            }
            palette[i] = nodes.length + joints.size();
            joints.add(new ModelRig.Joint(node, inverse));
        }
        return palette;
    }

    private List<ModelRig.Clip> animations() {
        var clips = new ArrayList<ModelRig.Clip>();
        var names = new HashSet<String>();
        var animations = array("animations");
        require(animations.size() <= 64, "Too many GLB animations (limit 64)");
        for (int i = 0; i < animations.size(); i++) {
            JsonObject clip = animations.get(i).getAsJsonObject();
            String name = clip.has("name") ? clip.get("name").getAsString() : "";
            if (name.isBlank()) name = "Animation " + (i + 1);
            require(name.length() <= 128, "GLB animation name exceeds 128 characters");
            String base = name;
            for (int n = 2; !names.add(name); n++) name = base + " (" + n + ")";
            var tracks = new ArrayList<ModelRig.Track>();
            var targets = new HashSet<String>();
            float duration = 0;
            var samplers = clip.getAsJsonArray("samplers");
            for (var channel : clip.getAsJsonArray("channels")) {
                checkCancelled();
                require(++channels <= 2048, "Too many GLB animation channels (limit 2048)");
                var c = channel.getAsJsonObject();
                var target = c.getAsJsonObject("target");
                String path = target.get("path").getAsString();
                if (path.equals("weights")) continue; // Morph targets are outside the skeletal pipeline.
                int node = integer(target, "node");
                require(node < nodes.length, "Invalid GLB animation target");
                if (!visited.contains(node)) continue; // animation for a different scene
                require(nodes[node].matrix() == null && targets.add(node + "/" + path),
                    "A GLB animation needs unique translation, rotation or scale channels on TRS nodes");
                int sampler = integer(c, "sampler");
                require(sampler < samplers.size(), "Invalid GLB animation sampler");
                var track = track(node, path, samplers.get(sampler).getAsJsonObject());
                duration = Math.max(duration, track.times()[track.times().length - 1]);
                tracks.add(track);
            }
            if (!tracks.isEmpty()) clips.add(new ModelRig.Clip(name, duration, List.copyOf(tracks)));
        }
        return clips;
    }

    private ModelRig.Track track(int node, String path, JsonObject sampler) {
        ModelRig.Property property;
        ModelRig.Curve curve;
        try {
            property = ModelRig.Property.valueOf(path);
            curve = sampler.has("interpolation") ? ModelRig.Curve.valueOf(sampler.get("interpolation").getAsString())
                : ModelRig.Curve.LINEAR;
        } catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Invalid GLB animation path or interpolation"); }
        int width = property == ModelRig.Property.rotation ? 4 : 3;
        boolean cubic = curve == ModelRig.Curve.CUBICSPLINE;
        var in = access(integer(sampler, "input"), "TIME", 1);
        var out = access(integer(sampler, "output"), width == 4 ? "ROTATION" : "VEC3", width);
        require(in.count <= 65536 - keys, "Too many GLB animation keys (limit 65536)");
        keys += in.count;
        require(out.count == in.count * (cubic ? 3 : 1), "GLB animation key and value counts differ");
        float[] times = new float[in.count], values = new float[out.count * width];
        for (int k = 0; k < times.length; k++) {
            times[k] = in.component(k, 0);
            require(times[k] >= 0 && times[k] <= 86400 && (k == 0 || times[k] > times[k - 1]),
                "GLB animation times must increase from 0 to at most 86400 seconds");
        }
        for (int k = 0; k < out.count; k++) {
            if ((k & 1023) == 0) checkCancelled();
            float norm = 0;
            for (int c = 0; c < width; c++) {
                float value = out.component(k, c);
                require(Math.abs(value) <= 1_000_000, "Invalid GLB animation value");
                values[width * k + c] = value;
                norm += value * value;
            }
            if (width == 4 && (!cubic || k % 3 == 1))
                require(Math.abs(norm - 1) < 0.01f, "Invalid GLB animation quaternion");
        }
        return new ModelRig.Track(node, property, curve, times, values);
    }

    private ByteBuffer view(int id) {
        JsonObject view = object("bufferViews", id);
        int offset = integer(view, "byteOffset", 0), length = integer(view, "byteLength");
        require(integer(view, "buffer") == 0 && length > 0 && offset <= bin.limit() - length, "GLB buffer view outside binary chunk");
        return bin.slice(offset, length).order(ByteOrder.LITTLE_ENDIAN);
    }

    private record Access(ByteBuffer data, int offset, int count, int stride, int type) {
        int readIndex(int i) {
            int p = offset + i * stride;
            return switch (type) {
                case 5121 -> Byte.toUnsignedInt(data.get(p));
                case 5123 -> Short.toUnsignedInt(data.getShort(p));
                default -> data.getInt(p);
            };
        }

        int joint(int i, int axis) {
            int p = offset + i * stride;
            return type == 5121 ? Byte.toUnsignedInt(data.get(p + axis)) : Short.toUnsignedInt(data.getShort(p + axis * 2));
        }

        float component(int i, int axis) {
            int p = offset + i * stride;
            return switch (type) {
                case 5120 -> Math.max(-1, data.get(p + axis) / 127f);
                case 5122 -> Math.max(-1, data.getShort(p + 2 * axis) / 32767f);
                case 5121 -> Byte.toUnsignedInt(data.get(p + axis)) / 255f;
                case 5123 -> Short.toUnsignedInt(data.getShort(p + 2 * axis)) / 65535f;
                default -> data.getFloat(p + 4 * axis);
            };
        }

        Vector3f vector(int i) {
            int p = offset + i * stride;
            return new Vector3f(data.getFloat(p), data.getFloat(p + 4), data.getFloat(p + 8));
        }
    }

    private Access access(int id, String expected, int dimensions) {
        JsonObject a = object("accessors", id);
        String shape = switch (expected) {
            case "TIME" -> "SCALAR";
            case "JOINTS", "WEIGHTS", "ROTATION" -> "VEC4";
            default -> expected;
        };
        require(!a.has("sparse") && shape.equals(a.get("type").getAsString()), "Expected a non-sparse GLB " + expected);
        int type = integer(a, "componentType");
        require(!a.has("normalized") || (a.get("normalized").isJsonPrimitive()
            && a.getAsJsonPrimitive("normalized").isBoolean()), "Expected a boolean GLB normalized flag");
        boolean normalized = a.has("normalized") && a.get("normalized").getAsBoolean();
        boolean small = type == 5121 || type == 5123;
        boolean valid = switch (expected) {
            case "SCALAR" -> (small || type == 5125) && !normalized;
            case "JOINTS" -> small && !normalized;
            case "WEIGHTS", "VEC2" -> (type == 5126 && !normalized) || (small && normalized);
            case "ROTATION" -> (type == 5126 && !normalized) || (normalized && (small || type == 5120 || type == 5122));
            default -> type == 5126 && !normalized;
        };
        require(valid, "Unsupported GLB component type for " + expected);
        int unit = type <= 5121 ? 1 : type <= 5123 ? 2 : 4;
        int viewId = integer(a, "bufferView");
        ByteBuffer bytes = view(viewId);
        JsonObject bufferView = object("bufferViews", viewId);
        require(integer(bufferView, "byteOffset", 0) % unit == 0, "Misaligned GLB buffer view");
        int stride = integer(bufferView, "byteStride", unit * dimensions);
        int offset = integer(a, "byteOffset", 0), count = integer(a, "count");
        require(count > 0 && stride >= dimensions * unit && stride <= 252 && stride % unit == 0 && offset % unit == 0
            && offset + (count - 1L) * stride + dimensions * unit <= bytes.limit(), "Invalid GLB accessor range or stride");
        return new Access(bytes, offset, count, stride, type);
    }

    private void geometry(int id, ModelRig.Frame bind, int node, int[] palette) throws IOException {
        boolean mirrored = palette == null && bind.transforms[node].determinant3x3() < 0;
        for (var p : object("meshes", id).getAsJsonArray("primitives")) {
            require(++primitiveCount <= 1024, "Too many GLB primitives");
            JsonObject primitive = p.getAsJsonObject();
            int mode = integer(primitive, "mode", 4);
            require(mode >= 4 && mode <= 6, "Expected triangle, strip or fan geometry");
            JsonObject attributes = primitive.getAsJsonObject("attributes");
            Access pos = access(integer(attributes, "POSITION"), "VEC3", 3);
            mesh.countVertices(pos.count);
            Access normals = attributes.has("NORMAL") ? access(integer(attributes, "NORMAL"), "VEC3", 3) : null;
            Access uv = attributes.has("TEXCOORD_0") ? access(integer(attributes, "TEXCOORD_0"), "VEC2", 2) : null;
            require((normals == null || normals.count == pos.count) && (uv == null || uv.count == pos.count),
                "GLB attributes have different vertex counts");
            Access indices = primitive.has("indices") ? access(integer(primitive, "indices"), "SCALAR", 1) : null;
            int count = indices == null ? pos.count : indices.count;
            require(count >= 3 && (mode != 4 || count % 3 == 0), "Invalid triangle index count");
            require((mode == 4 ? count / 3 : count - 2) <= MAX_TRIANGLES - mesh.triangles, "Too many triangles (limit 32768)");
            Material material = primitive.has("material") ? material(integer(primitive, "material")) : Material.WHITE;
            Access joint = null, weight = null;
            if (palette != null) {
                require(!attributes.has("JOINTS_1") && !attributes.has("WEIGHTS_1"), "Export GLB with up to 4 joint weights per vertex");
                joint = access(integer(attributes, "JOINTS_0"), "JOINTS", 4);
                weight = access(integer(attributes, "WEIGHTS_0"), "WEIGHTS", 4);
                require(joint.count == pos.count && weight.count == pos.count, "GLB skin attribute counts differ");
            }
            Vertex[] vertices = new Vertex[pos.count];
            for (int i = 0; i < pos.count; i++) {
                if ((i & 1023) == 0) checkCancelled();
                int[] ids = null;
                float[] weights = null;
                if (palette != null) {
                    ids = new int[4];
                    weights = new float[4];
                    float sum = 0;
                    for (int c = 0; c < 4; c++) {
                        int index = joint.joint(i, c);
                        require(index < palette.length, "GLB joint index out of range");
                        ids[c] = palette[index];
                        float w = weight.component(i, c);
                        require(w >= 0 && w <= 1, "Invalid GLB skin weight");
                        sum += weights[c] = w;
                    }
                    require(sum > 1e-8f, "All GLB skin weights are zero");
                    for (int c = 0; c < 4; c++) weights[c] /= sum;
                }
                var binding = new ModelRig.Binding(pos.vector(i), normals == null ? null : normals.vector(i), node, ids, weights);
                require(binding.normal() == null || binding.normal().isFinite(), "Invalid vertex normal");
                var point = new Vector3f();
                var normal = new Vector3f();
                binding.transform(bind, point, normal, new Vector3f());
                vertices[i] = new Vertex(point, uv == null ? 0 : uv.component(i, 0), uv == null ? 0 : uv.component(i, 1),
                    normal, mesh.rig == null ? null : binding);
            }
            for (int i = 2; i < count; i += mode == 4 ? 3 : 1) {
                Vertex a = at(vertices, indices, mode == 6 ? 0 : i - 2);
                Vertex b = at(vertices, indices, i - 1);
                Vertex c = at(vertices, indices, i);
                boolean swap = mirrored ^ (mode == 5 && (i & 1) != 0);
                mesh.triangle(material, a, swap ? c : b, swap ? b : c);
            }
        }
    }

    private static Vertex at(Vertex[] points, Access access, int i) {
        int index = access == null ? i : access.readIndex(i);
        require(index >= 0 && index < points.length, "GLB vertex index out of range");
        return points[index];
    }

    private Material material(int id) throws IOException {
        JsonObject mat = object("materials", id);
        JsonObject pbr = mat.has("pbrMetallicRoughness") ? mat.getAsJsonObject("pbrMetallicRoughness") : new JsonObject();
        float[] color = pbr.has("baseColorFactor") ? values(pbr, "baseColorFactor", 4) : new float[]{1, 1, 1, 1};
        for (float channel : color) require(channel >= 0 && channel <= 1, "GLB baseColorFactor must be in [0, 1]");
        String alpha = mat.has("alphaMode") ? mat.get("alphaMode").getAsString() : "OPAQUE";
        int threshold = switch (alpha) {
            case "BLEND" -> -1;
            case "OPAQUE" -> 0;
            case "MASK" -> {
                float cutoff = 0.5f;
                if (mat.has("alphaCutoff")) {
                    var value = mat.get("alphaCutoff");
                    require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(), "Expected numeric GLB alphaCutoff");
                    cutoff = value.getAsFloat();
                }
                require(Float.isFinite(cutoff) && cutoff >= 0, "Invalid GLB alphaCutoff");
                if (cutoff == 0) yield 0;
                if (color[3] < cutoff) yield 256;
                yield (int) Math.ceil(255.0 * cutoff / color[3]);
            }
            default -> throw new IllegalArgumentException("Expected GLB alphaMode OPAQUE, MASK or BLEND");
        };
        if (threshold >= 0) color[3] = threshold == 256 ? 0 : 1;
        int texture = -1;
        if (pbr.has("baseColorTexture")) {
            JsonObject info = pbr.getAsJsonObject("baseColorTexture");
            require(integer(info, "texCoord", 0) == 0, "Only TEXCOORD_0 is supported");
            int source = integer(object("textures", integer(info, "index")), "source");
            TextureKey key = new TextureKey(source, threshold);
            if (!images.containsKey(key)) {
                JsonObject image = object("images", source);
                require(image.has("bufferView") && !image.has("uri"), "Embed GLB textures as binary buffer views");
                String mime = image.get("mimeType").getAsString();
                require(mime.equals("image/png") || mime.equals("image/jpeg"), "GLB textures must be PNG or JPEG");
                ByteBuffer data = view(integer(image, "bufferView"));
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                images.put(key, mesh.image(bytes, mime.equals("image/jpeg"), threshold));
            }
            texture = images.get(key);
        }
        return Material.of(texture, color[0], color[1], color[2], color[3]);
    }
}
