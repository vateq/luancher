package dev.luancher.mod;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.io.File;
import java.util.*;
import java.util.zip.ZipFile;

import static dev.luancher.mod.MixinChecks.*;

/** Verify placement in the resulting methods, including handlers which allow zero matches. */
final class HookChecks {
    /** Load the local API hooks first to expose earlier cancellation, wrapping and competing injectors.
     * Ignore server-only entries and configs gated by plugins (they need a real Fabric game provider). */
    static void addFabricConfigs() throws Exception {
        var configs = new TreeSet<String>();
        for (String file : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!new File(file).getName().startsWith("fabric-") || !file.endsWith(".jar")) continue;
            try (var jar = new ZipFile(file)) {
                if (jar.getEntry("fabric.mod.json") == null) continue;
                var meta = json(jar, "fabric.mod.json");
                if (!meta.has("mixins") || !meta.get("id").getAsString().startsWith("fabric-")
                        || meta.has("environment") && "server".equals(meta.get("environment").getAsString())) continue;
                for (var entry : meta.getAsJsonArray("mixins")) {
                    String path;
                    if (entry.isJsonPrimitive()) path = entry.getAsString();
                    else {
                        var obj = entry.getAsJsonObject();
                        if (obj.has("environment") && "server".equals(obj.get("environment").getAsString())) continue;
                        path = obj.get("config").getAsString();
                    }
                    var config = json(jar, path);
                    if (config.has("plugin")) continue;
                    configs.add(path);
                }
            }
        }
        require(configs.contains("fabric-screen-api-v1.mixins.json"), "Missing local Fabric Screen API mixins");
        for (var config : configs) org.spongepowered.asm.mixin.Mixins.addConfiguration(config);
        System.out.println("Shared-target check with " + configs.size() + " Fabric API configurations");
    }

    /** A merged handler executes in net.minecraft, outside the mod package. Catch IllegalAccessError
     * and stale helper descriptors here instead of on the first frame that uses a feature. */
    private final Map<String, ClassNode> helpers = new HashMap<>();

    private void checkAccess(ZipFile jar, AbstractInsnNode op) {
        String owner, name, desc;
        if (op instanceof MethodInsnNode m) { owner = m.owner; name = m.name; desc = m.desc; }
        else if (op instanceof FieldInsnNode f) { owner = f.owner; name = f.name; desc = f.desc; }
        else return;
        if (!owner.startsWith("dev/luancher/mod/")) return;
        var target = helpers.computeIfAbsent(owner, n -> node(read(jar, n + ".class")));
        boolean accessible = op instanceof MethodInsnNode
            ? target.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc) && (m.access & Opcodes.ACC_PUBLIC) != 0)
            : target.fields.stream().anyMatch(f -> f.name.equals(name) && f.desc.equals(desc) && (f.access & Opcodes.ACC_PUBLIC) != 0);
        require((target.access & Opcodes.ACC_PUBLIC) != 0 && accessible, "Inaccessible mixin helper: " + owner + "." + name + desc);
    }

    private final Map<String, Set<String>> methods = new TreeMap<>();
    private final Set<String> validated = new HashSet<>();
    private int sites;
    private final Set<String> fabricApplied = new TreeSet<>();
    private final Set<String> sharedCalls = new TreeSet<>();

    void inspect(ZipFile jar, byte[] bytes) {
        var c = new ClassNode();
        new ClassReader(bytes).accept(c, ClassReader.SKIP_FRAMES);
        for (var m : c.methods) for (var op : m.instructions) checkAccess(jar, op);
        Set<String> fabric = new HashSet<>();
        for (var m : c.methods) if (m.visibleAnnotations != null) for (var a : m.visibleAnnotations) {
            if (a.desc.endsWith("/MixinMerged;") && value(a, "mixin").toString().startsWith("net.fabricmc.")) {
                fabricApplied.add(value(a, "mixin").toString());
                fabric.add(m.name + m.desc);
            }
        }
        for (var m : c.methods) {
            if (m.name.contains("luancher$")) continue;
            if (!fabric.isEmpty()) {
                StringJoiner order = new StringJoiner(" -> ");
                boolean ours = false, api = false;
                for (var insn : m.instructions) {
                    if (!(insn instanceof MethodInsnNode call) || !call.owner.equals(c.name)) continue;
                    if (call.name.contains("luancher$")) { ours = true; order.add("Lua"); }
                    if (fabric.contains(call.name + call.desc)) { api = true; order.add("API"); }
                }
                if (ours && api) sharedCalls.add(m.name + " " + order);
            }
            for (var insn : m.instructions) {
                if (!(insn instanceof MethodInsnNode hook) || !hook.owner.equals(c.name) || !hook.name.contains("luancher$")) continue;
                sites++;
                if (m.name.equals("alignWithEntity") && hook.name.contains("luancher$freelook"))
                    validated.add("alignWithEntity.setRotation");
                methods.computeIfAbsent(c.name, k -> new TreeSet<>()).add(m.name);
                if (m.name.equals("getTickTargetMillis")) {
                    int returns = 0;
                    for (var op : m.instructions) if (op.getOpcode() == Opcodes.FRETURN) {
                        var prev = op.getPrevious();
                        require(prev instanceof MethodInsnNode call && call.name.contains("luancher$timer"), "unguarded timer return");
                        returns++;
                    }
                    require(returns == 2, "Check normal and tick-rate adjusted paths");
                }
                if (m.name.equals("setServerVerifiedBlockState")) {
                    int prediction = index(m, "updateKnownServerState"), write = index(m, "setBlock");
                    require(prediction < write && write < m.instructions.indexOf(hook), "prediction must not discard a local edit");
                    boolean bypass = false;
                    for (var op : m.instructions) if (op instanceof JumpInsnNode jump && jump.getOpcode() == Opcodes.IFNE
                        && m.instructions.indexOf(jump) > prediction && m.instructions.indexOf(jump.label) > m.instructions.indexOf(hook))
                        bypass = true;
                    require(bypass, "deferred predictions must skip BlockSync");
                }
                if (m.name.equals("syncBlockState"))
                    require(index(m, "setBlock") < m.instructions.indexOf(hook) && hook.getNext().getOpcode() == Opcodes.RETURN,
                        "same-state prediction must reach BlockSync");
                if (m.name.equals("handleExplosion") || m.name.equals("handleSetEntityMotion"))
                    require(index(m, "ensureRunningOnSameThread") < m.instructions.indexOf(hook), "reading the player on Netty");
                if (m.name.equals("renderFrame"))
                    require(m.instructions.indexOf(hook) < index(m, "logFrameDuration"), "wrong frame clock");
                validated.add(m.name);
            }
        }
    }

    private static int index(MethodNode m, String name) {
        for (var op : m.instructions) if (op instanceof MethodInsnNode call && call.name.equals(name))
            return m.instructions.indexOf(op);
        throw new AssertionError(m.name + " missing " + name);
    }

    void finish() throws Exception {
        var missing = new TreeSet<>(List.of("setServerVerifiedBlockState", "syncBlockState", "getTickTargetMillis",
            "handleExplosion", "handleSetEntityMotion", "renderFrame", "finalizeGizmoCollection", "alignWithEntity", "alignWithEntity.setRotation",
            "calculateFov", "getMaxZoom", "extractRenderState", "display", "appendItemLayers", "createParticle", "compile"));
        missing.removeAll(validated);
        require(missing.isEmpty(), "Missing transformed hooks: " + missing);
        // Inspect only the resolved API jars for this build. A shared target is a review hint, not a conflict.
        var overlaps = new TreeSet<String>();
        int jars = 0;
        for (String file : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!new File(file).getName().startsWith("fabric-") || !file.endsWith(".jar")) continue;
            try (var jar = new ZipFile(file)) {
                if (jar.getEntry("fabric.mod.json") == null) continue;
                jars++;
                for (var entry : Collections.list(jar.entries())) {
                    String path = entry.getName();
                    if (!path.contains("/mixin/") || !path.endsWith(".class")) continue;
                    var mix = node(read(jar, path));
                    if (mix.invisibleAnnotations == null) continue;
                    for (var a : mix.invisibleAnnotations) if (a.desc.endsWith("/Mixin;")) {
                        for (var type : (List<?>) value(a, "value")) checkOverlap(((Type) type).getInternalName(), mix, overlaps);
                        for (var type : (List<?>) value(a, "targets")) checkOverlap(type.toString().replace('.', '/'), mix, overlaps);
                    }
                }
            }
        }
        if (Boolean.getBoolean("checks.fabricHooks")) {
            require(!fabricApplied.isEmpty() && !sharedCalls.isEmpty(), "Fabric API configured without applied handlers");
            System.out.println("Fabric mixins applied to shared classes: " + fabricApplied.size() + ", direct calls: " + sharedCalls);
        }
        System.out.println("Hook checks passed: " + sites + " injected calls, " + helpers.size() + " helper classes. Shared Fabric targets (" + jars + " jars): " + overlaps);
    }

    private void checkOverlap(String target, ClassNode mix, Set<String> hits) {
        var ours = methods.get(target);
        if (ours == null) return;
        for (var m : mix.methods) if (m.visibleAnnotations != null) for (var annotation : m.visibleAnnotations) {
            Object selectors = value(annotation, "method");
            if (!(selectors instanceof List<?> list)) continue;
            for (var selector : list) {
                String name = selector.toString().split("\\(", 2)[0];
                if (ours.contains(name)) hits.add(mix.name.substring(mix.name.lastIndexOf('/') + 1) + "." + name);
            }
        }
    }
}
