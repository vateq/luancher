package dev.luancher.mod;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Standalone checks. Run with src/test/offline.gradle. No Minecraft runtime or GPU. */
public final class ModelImporterChecks {
    private static int checks;
    private static final String POINTS = "v 0 0 0\nv 1 0 0\nv 0 1 0\n";
    private static final String JSON = """
        {"asset":{"version":"2.0"},"buffers":[{"byteLength":%d}],
         "bufferViews":[{"buffer":0,"byteLength":48,"byteStride":16},
                        {"buffer":0,"byteOffset":48,"byteLength":6},
                        {"buffer":0,"byteOffset":56,"byteLength":%d}],
         "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                      {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"},
                      {"bufferView":0,"byteOffset":12,"componentType":5123,"normalized":true,"count":3,"type":"VEC2"}],
         "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":2},"indices":1,"material":0}]}],
         "materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0},"baseColorFactor":[1,0,0.5,1]}}],
         "textures":[{"source":0}],"images":[{"bufferView":2,"mimeType":"image/png"}],
         "nodes":[{"translation":[2,1,-1],"children":[1]},{"mesh":0,"scale":[2,3,1]}],"scenes":[{"nodes":[0]}]}
        """;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("."), "model-checks-");
        try {
            byte[] png = png(2);
            obj(root, png);
            glb(root, png);
            placement();
            jobs(root);
            concave(root);
            animation(root);
            System.out.println("Model importer checks passed: " + checks);
        } finally {
            try (var files = Files.list(root)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(root);
        }
    }

    private static byte[] png(int width) throws IOException {
        var image = new BufferedImage(width, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0x7F102030);
        image.setRGB(1, 0, 0xFF0080FF);
        var bytes = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(bytes)) {
            ImageIO.write(image, "png", stream);
        }
        return bytes.toByteArray();
    }

    private static void obj(Path root, byte[] png) throws Exception {
        Files.write(root.resolve("hat color.png"), png);
        Files.writeString(root.resolve("hat.mtl"), "newmtl gold\nKd 1 0.5 0\nTr 0.25\nmap_Kd \"hat color.png\"\n");
        String source = "\uFEFFmtllib hat.mtl\n" + POINTS + "v -1 0 0\nvt 0.25 0.75\nvn 0 0 2\n"
            + "usemtl gold\nf -4/1/1 -3/1/1 -2/1/1 -1/1/1 # quad\n";
        Files.writeString(root.resolve("hat.OBJ"), source);
        ModelMesh mesh = ModelMesh.load(root, "hat.OBJ");
        check(mesh.vertices == 4 && mesh.triangles == 2, "OBJ quad");
        check(mesh.min.x == -1 && mesh.max.y == 1, "OBJ bounds");
        var batch = mesh.batches.get(new ModelMesh.Material(0, 0xBFFF8000));
        check(batch != null && batch.size == 6 * ModelMesh.STRIDE, "MTL color and transparency");
        check(batch.data[3] == 0.25f && batch.data[4] == 0.25f && batch.data[7] == 1, "OBJ UV and normal");
        check(Arrays.equals(mesh.images.getFirst().abgr(), new int[]{0x7F302010, 0xFFFF8000}), "RGBA byte order");
        reject(() -> ModelMesh.load(root, "../hat.OBJ"), "leaves");
        reject(() -> ModelMesh.load(root, root.resolve("hat.OBJ").toAbsolutePath().toString()), "relative");
        reject(() -> ModelMesh.load(root, "hat.mtl"), ".obj");
        badObj(root, POINTS, "No triangles");
        badObj(root, POINTS + "f 1 2 0", "index");
        badObj(root, POINTS + "f -4 1 2", "index");
        badObj(root, POINTS + "f 1 2 3/1", "index");
        badObj(root, "v NaN 0 0", "coordinate");
        badObj(root, "mtllib ../bad.mtl", "leaves");
        badObj(root, "#".repeat(65537), "too long");
        badObj(root, "v 0 0 0\n".repeat(ModelMesh.MAX_VERTICES + 1), "vertex count");
        badObj(root, POINTS + "f 1 2 3\n".repeat(ModelMesh.MAX_TRIANGLES + 1), "Too many triangles");
        Files.write(root.resolve("hat color.png"), png(2049));
        badObj(root, source, "Texture too large");
        Files.write(root.resolve("hat color.png"), png);
        Files.writeString(root.resolve("bad.mtl"), "newmtl x\nmap_Kd ../escape.png");
        badObj(root, "mtllib bad.mtl", "leaves");
        try (var out = Files.newByteChannel(root.resolve("bad.obj"), java.nio.file.StandardOpenOption.WRITE)) {
            out.position(ModelMesh.MAX_BYTES);
            out.write(ByteBuffer.wrap(new byte[1]));
        }
        reject(() -> ModelMesh.load(root, "bad.obj"), "16 MiB");
    }

    private static void badObj(Path root, String text, String error) throws Exception {
        Files.writeString(root.resolve("bad.obj"), text);
        reject(() -> ModelMesh.load(root, "bad.obj"), error);
    }

    private static byte[] container(String json, byte[] bin) {
        byte[] text = json.getBytes(StandardCharsets.UTF_8);
        int size = (text.length + 3) & ~3;
        int length = (bin.length + 3) & ~3;
        var data = ByteBuffer.allocate(28 + size + length).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46546C67).putInt(2).putInt(data.capacity()).putInt(size).putInt(0x4E4F534A).put(text);
        while (data.position() % 4 != 0) data.put((byte) ' ');
        return data.putInt(length).putInt(0x004E4942).put(bin).array();
    }

    private static void glb(Path root, byte[] png) throws Exception {
        var bin = ByteBuffer.allocate(56 + png.length).order(ByteOrder.LITTLE_ENDIAN);
        bin.putFloat(0).putFloat(0).putFloat(0).putInt(65535);
        bin.putFloat(1).putFloat(0).putFloat(0).putInt(0);
        bin.putFloat(0).putFloat(1).putFloat(0).putInt(-1);
        bin.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0).put(png);
        String json = JSON.formatted(bin.capacity(), png.length);
        byte[] valid = container(json, bin.array());
        Files.write(root.resolve("hat.glb"), valid);
        ModelMesh mesh = ModelMesh.load(root, "hat.glb");
        check(mesh.vertices == 3 && mesh.triangles == 1, "GLB indices");
        check(mesh.min.x == 2 && mesh.min.y == 1 && mesh.max.x == 4 && mesh.max.y == 4 && mesh.min.z == -1, "node transforms");
        check(mesh.images.getFirst().abgr()[0] == 0xFF302010, "default GLB material is opaque");
        String blend = json.replace("\"pbrMetallicRoughness\"", "\"alphaMode\":\"BLEND\",\"pbrMetallicRoughness\"");
        Files.write(root.resolve("blend.glb"), container(blend, bin.array()));
        var transparent = ModelMesh.load(root, "blend.glb");
        check(transparent.images.getFirst().abgr()[0] == 0x7F302010, "embedded PNG blend");
        var material = transparent.batches.keySet().iterator().next();
        check(transparent.translucent(material, -1) && !mesh.translucent(material, -1)
            && mesh.translucent(material, 0x7FFFFFFF), "texture and attachment opacity");
        Files.write(root.resolve("mask.glb"), container(blend.replace("BLEND", "MASK"), bin.array()));
        var mask = ModelMesh.load(root, "mask.glb");
        check(mask.images.getFirst().abgr()[0] == 0x00302010 && mask.images.getFirst().abgr()[1] == 0xFFFF8000
            && !mask.translucent(material, -1), "alpha cutoff");
        badGlb(root, container(blend.replace("BLEND", "BAD"), bin.array()), "alphaMode");
        badGlb(root, container(blend.replace("BLEND\"", "MASK\",\"alphaCutoff\":-1"), bin.array()), "alphaCutoff");
        var batch = mesh.batches.get(new ModelMesh.Material(0, 0xFFFF0080));
        check(batch != null && batch.data[3] == 1 && batch.data[4] == 0 && batch.data[7] == 1, "normalized UV and face normal");
        for (int length : new int[]{0, 3, 19, 20, 32, valid.length - 1})
            badGlb(root, Arrays.copyOf(valid, length), length < 20 ? "header" : "length");
        badGlb(root, container("[".repeat(65) + "]".repeat(65), bin.array()), "deeply");
        badGlb(root, container(json.replace("[1]", "[0]"), bin.array()), "Repeated node");
        badGlb(root, container(json.replace("\"byteOffset\":48", "\"byteOffset\":2147483647"), bin.array()), "outside");
        badGlb(root, container(json.replace("\"count\":3", "\"count\":2147483647"), bin.array()), "range");
        badGlb(root, container(json.replace("Stride\":16", "Stride\":4"), bin.array()), "stride");
        badGlb(root, container(json.replace("\"bufferView\":2", "\"uri\":\"../x.png\""), bin.array()), "Embed");
        badGlb(root, container(json.replace("\"mesh\":0", "\"mesh\":-1"), bin.array()), "Negative");
        badGlb(root, container(json.replace("\"indices\":1", "\"indices\":1,\"mode\":1"), bin.array()), "triangle");
        badGlb(root, container(json.replace("2,1,-1", "2,\"1\",-1"), bin.array()), "numeric");
        badGlb(root, container(json.replace("\"normalized\":true", "\"normalized\":1"), bin.array()), "boolean");
        badGlb(root, container(json.replace("\"componentType\":5126", "\"componentType\":5126,\"normalized\":true"),
            bin.array()), "component type");
        badGlb(root, container(json.replace("\"byteOffset\":48", "\"byteOffset\":49"), bin.array()), "Misaligned");
        badGlb(root, container(json, bin.putShort(52, (short) 3).array()), "index");
        badGlb(root, container(json, bin.putShort(52, (short) 2).putFloat(0, Float.NaN).array()), "position");
    }

    private static void placement() throws Exception {
        var fit = new ModelApi.Options(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, true, true, false);
        var sleeping = new ModelApi.Options(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, false, false, true);
        check(ModelPlacement.visible(fit, true, false) && !ModelPlacement.visible(fit, false, true), "visibility defaults");
        check(!ModelPlacement.visible(sleeping, true, false) && ModelPlacement.visible(sleeping, false, true), "sleep option");
        for (float scale : new float[]{0.5f, 1, 1.75f}) for (float angle : new float[]{0, 30, 90, -90}) {
            var parent = new com.mojang.blaze3d.vertex.PoseStack();
            parent.scale(scale, scale, scale);
            parent.rotateDegrees(com.mojang.math.Axis.XP, angle);
            parent.translate(0, 1, 0);
            var baseline = new org.joml.Matrix4f(parent.last().pose());
            for (var part : ModelApi.Part.values()) {
                parent.pushPose();
                ModelPlacement.apply(parent, part, fit, true, true, true);
                var expected = baseline.transformPosition(0, part == ModelApi.Part.Head ? -1/16f : 0,
                    part == ModelApi.Part.Back ? 3/16f : 0, new org.joml.Vector3f());
                check(parent.last().pose().getTranslation(new org.joml.Vector3f()).distance(expected) < 1e-5,
                    "equipment follows rotated, scaled " + part);
                parent.popPose();
                check(parent.last().pose().equals(baseline), "one model moved another");
            }
        }
        var body = new com.mojang.blaze3d.vertex.PoseStack();
        ModelPlacement.apply(body, ModelApi.Part.Back, fit, false, true, false);
        check(body.last().pose().m32() == 1/16f, "chest armor without glider");
        body = new com.mojang.blaze3d.vertex.PoseStack();
        ModelPlacement.apply(body, ModelApi.Part.Back, ModelApi.Options.DEFAULT, false, true, true);
        check(body.last().pose().m32() == 0, "opt-in equipment clearance");
        var near = new org.joml.Matrix4f().translate(0, 0, -1);
        var far = new org.joml.Matrix4f().translate(0, 0, -8);
        var center = new org.joml.Vector3f();
        check(ModelPlacement.transparentOrder(far, center) > 0 &&
            ModelPlacement.transparentOrder(far, center) < ModelPlacement.transparentOrder(near, center), "blend order");
        ModelApi.checkAttachments(128, 131072);
        reject(() -> ModelApi.checkAttachments(129, 1), "128");
        reject(() -> ModelApi.checkAttachments(1, 131073), "131072");
    }

    private static void badGlb(Path root, byte[] bytes, String error) throws Exception {
        Files.write(root.resolve("bad.glb"), bytes);
        reject(() -> ModelMesh.load(root, "bad.glb"), error);
    }

    private static void concave(Path root) throws Exception {
        // A U-shaped polygon. A fan would paint over the notch. Check both winding directions in the YZ plane.
        String points = "v 2 0 0\nv 2 3 0\nv 2 3 3\nv 2 2 3\nv 2 2 1\nv 2 1 1\nv 2 1 3\nv 2 0 3\n";
        for (String face : new String[]{"1 2 3 4 5 6 7 8", "-1 -2 -3 -4 -5 -6 -7 -8"}) {
            Files.writeString(root.resolve("u.obj"), points + "f " + face);
            var mesh = ModelMesh.load(root, "u.obj");
            check(mesh.triangles == 6, "concave corner count");
            float[] data = mesh.batches.get(ModelMesh.Material.WHITE).data;
            float total = 0;
            for (int i = 0; i < data.length; i += 24) {
                float cross = (data[i+9]-data[i+1])*(data[i+18]-data[i+2]) - (data[i+10]-data[i+2])*(data[i+17]-data[i+1]);
                check(cross * (face.startsWith("-") ? -1 : 1) > 0, "ear winding");
                total += Math.abs(cross) * 0.5f;
            }
            check(total == 7, "concave area");
        }
        badObj(root, "v 0 0 0\nv 1 1 0\nv 0 1 0\nv 1 0 0\nf 1 2 3 4", "intersecting");
    }

    private static void animation(Path root) throws Exception {
        String json = """
            {"asset":{"version":"2.0"},"buffers":[{"byteLength":220}],
             "bufferViews":[{"buffer":0,"byteLength":220}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                          {"bufferView":0,"byteOffset":36,"componentType":5121,"count":3,"type":"VEC4"},
                          {"bufferView":0,"byteOffset":48,"componentType":5121,"normalized":true,"count":3,"type":"VEC4"},
                          {"bufferView":0,"byteOffset":60,"componentType":5126,"count":2,"type":"MAT4"},
                          {"bufferView":0,"byteOffset":188,"componentType":5126,"count":2,"type":"SCALAR"},
                          {"bufferView":0,"byteOffset":196,"componentType":5126,"count":2,"type":"VEC3"}],
             "nodes":[{"translation":[1,0,0],"children":[1,2]},{"mesh":0,"skin":0},
                      {"translation":[2,0,0],"children":[3]},{"translation":[1,0,0]}],
             "skins":[{"inverseBindMatrices":3,"joints":[2,3]}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2}}]}],
             "animations":[{"name":"Reach","channels":[{"sampler":0,"target":{"node":3,"path":"translation"}}],
                           "samplers":[{"input":4,"output":5}]}]}
            """;
        var bin = ByteBuffer.allocate(220).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : new float[]{0,0,0, 1,0,0, 0,1,0}) bin.putFloat(v);
        bin.putInt(0).putInt(1).putInt(256);
        bin.putInt(255).putInt(255).putInt(127 + 128 * 256);
        for (int i = 2; i <= 3; i++)
            for (int j = 0; j < 16; j++) bin.putFloat(j == 12 ? -i : (j % 5 == 0 ? 1 : 0));
        bin.putFloat(0).putFloat(2);
        for (float v : new float[]{1,0,0, 3,0,0}) bin.putFloat(v);
        Files.write(root.resolve("rig.glb"), container(json, bin.array()));
        LuaScript owner = new LuaScript("rig", null, false);
        var mesh = await(owner, ModelImports.start(owner, root, "rig.glb")).mesh();
        var rig = mesh.rig;
        check(rig.animations().getFirst().get("Name").equals("Reach"), "clip name");
        var clip = rig.clips.getFirst();
        check(clip.duration() == 2, "clip length");
        var player = new ModelRig.Player();
        check(player.sample(rig, 0) == null, "rest by default");
        player.play(clip, true, 1, 0);
        var frame = player.sample(rig, 1_000_000_000L);
        check(frame == player.sample(rig, 1_000_000_000L), "shared frame");
        check(mesh.min.x == 1 && mesh.max.x == 2, "inverse binds at rest");
        var batch = mesh.batches.get(ModelMesh.Material.WHITE);
        float[] expected = {1, 3, 1 + 128/255f};
        for (int i = 0; i < 3; i++) {
            var p = new org.joml.Vector3f();
            batch.bindings[i].transform(frame, p, new org.joml.Vector3f(), new org.joml.Vector3f());
            check(Math.abs(p.x - expected[i]) < 1e-5, "weighted joint " + i);
        }
        var emitted = new java.util.ArrayList<Float>();
        var attributes = new java.util.ArrayList<String>();
        var vc = com.mojang.blaze3d.vertex.VertexConsumer.class;
        var vertices = (com.mojang.blaze3d.vertex.VertexConsumer) java.lang.reflect.Proxy.newProxyInstance(
            vc.getClassLoader(), new Class<?>[]{vc}, (proxy, method, args) -> {
                attributes.add(method.getName());
                switch (method.getName()) {
                    case "addVertex" -> emitted.add((float) args[1]);
                    case "setLight" -> check((int) args[0] == 123, "animated light");
                    case "setColor" -> check((int) args[0] == 0x80AABBCC, "animated tint");
                    case "setNormal" -> check(Math.abs((float) args[3]) == 1, "flat normal in animated pose");
                }
                return proxy;
            });
        ModelRenderer.drawAnimated(new com.mojang.blaze3d.vertex.PoseStack().last(), vertices, batch, frame, 0x80AABBCC, 123);
        check(emitted.size() == 4 && emitted.get(3).equals(emitted.get(2)), "triangle as quad");
        for (int i = 0; i < 3; i++) check(Math.abs(emitted.get(i) - expected[i]) < 1E-5, "animated output");
        check(attributes.size() == 24 && attributes.subList(0, 6).equals(java.util.List.of("addVertex",
            "setColor", "setUv", "setOverlay", "setLight", "setNormal")), "animated vertex layout");
        player.speed(0, 1_000_000_000L);
        check(player.time(5_000_000_000L) == 1, "pause");
        player.speed(2, 5_000_000_000L);
        check(player.time(5_750_000_000L) == 0.5, "resume and wrap");
        player.play(clip, false, 1, 0);
        check(player.sample(rig, 4_000_000_000L).transforms[3].m30() == 6, "hold final pose");
        player.stop();
        check(player.sample(rig, 10) == null, "stop");
        reject(() -> player.speed(1, 0), "Play");
        reject(() -> player.play(clip, false, Float.NaN, 0), "speed");
        String rigid = json.replace(",\"skin\":0", "").replace("\"node\":3", "\"node\":0");
        Files.write(root.resolve("node.glb"), container(rigid, bin.array()));
        var other = ModelMesh.load(root, "node.glb").rig;
        var rigidFrame = new ModelRig.Frame(other, other.clips.getFirst(), 1);
        check(rigidFrame.transforms[1].m30() == 2, "rigid child follows parent");
        var rotation = new ModelRig.Track(1, ModelRig.Property.rotation, ModelRig.Curve.LINEAR,
            new float[]{0,2}, new float[]{0,0,0,1, 0,0,1,0});
        var step = new ModelRig.Track(0, ModelRig.Property.scale, ModelRig.Curve.STEP,
            new float[]{0,2}, new float[]{1,1,1, 2,2,2});
        var cubic = new ModelRig.Track(0, ModelRig.Property.translation, ModelRig.Curve.CUBICSPLINE,
            new float[]{0,2}, new float[]{0,0,0, 0,0,0, 1,0,0, 0,0,0, 2,0,0, 0,0,0});
        var curves = new ModelRig.Clip("Curves", 2, java.util.List.of(rotation, step, cubic));
        var mat = new ModelRig.Frame(other, curves, 1).transforms[1];
        check(Math.abs(mat.m01() - 1) < 1e-5 && Math.abs(mat.m00()) < 1e-5, "quaternion and step");
        check(Math.abs(mat.m30() - 1.25) < 1e-5, "cubic tangents in seconds");
        check(new ModelRig.Frame(other, curves, 2).transforms[0].m00() == 2, "step endpoint");
        badGlb(root, container(json.replace("[2,3]", "[2,2]"), bin.array()), "duplicate joint");
        badGlb(root, container(json.replace("\"node\":3", "\"node\":9"), bin.array()), "target");
        badGlb(root, container(json.replace("\"output\":5", "\"output\":0"), bin.array()), "counts differ");
        badGlb(root, container(json, bin.putFloat(192, 0).array()), "increase");
        badGlb(root, container(json, bin.putFloat(192, 2).putInt(36, 9).array()), "joint index");
        badGlb(root, container(json, bin.putInt(36, 0).putInt(48, 0).array()), "weights are zero");
        check(ModelApi.Part.limb("/body/right_arm") == ModelApi.Part.RightHand, "animated right hand");
        check(ModelApi.Part.limb("/left_hind_leg") == ModelApi.Part.LeftLeg, "quadruped hind leg");
        check(ModelApi.Part.parse("Back") == ModelApi.Part.Back, "back");
        reject(() -> ModelApi.Part.parse("unknown"), "Expected");
        check(!ModelApi.active(), "no idle renderer work");
        anchors();
    }

    private static void anchors() {
        var anchors = new ModelRenderer.Anchors();
        var cube = new net.minecraft.client.model.geom.ModelPart.Cube(
            0, 0, -2, 0, -2, 4, 12, 4, 0, 0, 0, false, 64, 64, java.util.Set.of());
        var pose = new com.mojang.blaze3d.vertex.PoseStack.Pose();
        pose.translate(1, 2, 3);
        anchors.visit(pose, "/body", 0, cube);
        check(anchors.poses[ModelApi.Part.Body.ordinal()].pose().m31() == 2.375f, "body midpoint");
        check(anchors.poses[ModelApi.Part.Back.ordinal()].pose().m32() == 3.125f, "back surface");
        check(pose.pose().m31() == 2, "independent anchor matrices");
        pose.rotate(new org.joml.Quaternionf().rotateZ((float) Math.PI / 2));
        for (String part : new String[]{"/right_arm", "/left_arm", "/left_leg", "/right_leg", "/head"})
            anchors.visit(pose, part, 0, cube);
        for (var part : ModelApi.Part.values()) check(anchors.poses[part.ordinal()] != null, part.name());
        check(Math.abs(anchors.poses[ModelApi.Part.RightHand.ordinal()].pose().m30() - 0.375f) < 1E-5, "arm endpoint");
        check(Math.abs(anchors.poses[ModelApi.Part.LeftLeg.ordinal()].pose().m30() - 0.625f) < 1E-5, "leg midpoint");
        anchors.visit(pose, "/right_arm/right_hand", 0, cube);
        check(Math.abs(anchors.poses[ModelApi.Part.RightHand.ordinal()].pose().m30() - 0.625f) < 1E-5, "dedicated hand");
    }

    private static void jobs(Path root) throws Exception {
        LuaScript a = new LuaScript("a", null, false), b = new LuaScript("b", null, false);
        try {
            reject(() -> ModelImports.start(a, root, " "), "model path");
            reject(() -> ModelImports.start(a, root, "a".repeat(4097)), "model path");
            int id = ModelImports.start(a, root, "hat.glb");
            int bad = ModelImports.start(b, root, "bad.glb");
            reject(() -> ModelImports.start(a, root, "hat.OBJ"), "pending");
            reject(() -> ModelImports.poll(b, id), "Unknown");
            check(await(a, id).mesh().triangles == 1, "background result");
            reject(() -> ModelImports.poll(a, id), "collected");
            reject(() -> await(b, bad), "ModelService.Load");
            int released = ModelImports.start(a, root, "hat.glb");
            int other = ModelImports.start(b, root, "hat.OBJ");
            ModelApi.release(a);
            reject(() -> ModelImports.poll(a, released), "Unknown");
            check(await(b, other).mesh().triangles == 2, "owner isolation");
            int expired = ModelImports.start(a, root, "hat.OBJ");
            ModelImports.expire(System.nanoTime() + TimeUnit.MINUTES.toNanos(2));
            reject(() -> ModelImports.poll(a, expired), "expired");
        } finally {
            ModelImports.release(a);
            ModelImports.release(b);
        }
    }

    private static ModelImports.Result await(LuaScript owner, int id) throws Exception {
        long start = System.nanoTime();
        while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10)) {
            var result = ModelImports.poll(owner, id);
            if (result != null) return result;
            Thread.sleep(2);
        }
        throw new AssertionError("Model import timeout");
    }

    private interface Checked { void run() throws Exception; }

    private static void reject(Checked run, String expected) throws Exception {
        try {
            run.run();
            throw new AssertionError("Expected failure containing " + expected);
        } catch (IllegalArgumentException | IOException e) {
            check(e.getMessage() != null && e.getMessage().contains(expected), "Wrong failure for " + expected + " (" + e + ")");
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
