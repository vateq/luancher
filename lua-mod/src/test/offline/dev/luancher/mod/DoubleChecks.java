package dev.luancher.mod;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipFile;

import static dev.luancher.mod.MixinChecks.require;

/** The real game is read as bytecode only. Never resolve a "real" class through the doubles' class loader. */
final class DoubleChecks {
    private final Map<String, ClassNode> classes = new HashMap<>();
    private final ZipFile game;
    private int fields, methods;

    private DoubleChecks(ZipFile game) { this.game = game; }

    private ClassNode real(String name) {
        if (name == null || game.getEntry(name + ".class") == null) return null;
        return classes.computeIfAbsent(name, n -> MixinChecks.node(MixinChecks.read(game, n + ".class")));
    }

    private Integer find(ClassNode c, String name, String desc, boolean method) {
        if (c == null) return null;
        if (method) {
            for (var m : c.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m.access;
        } else {
            for (var f : c.fields) if (f.name.equals(name) && f.desc.equals(desc)) return f.access;
        }
        if (name.equals("<init>")) return null;
        for (String parent : c.interfaces) {
            Integer access = find(real(parent), name, desc, method);
            if (access != null) return access;
        }
        return find(real(c.superName), name, desc, method);
    }

    // Observation fields and data-only constructors are never supplied to production javac.
    private static final Set<String> FIXTURE = Set.of(
        "TextInputManager.owner", "Gui.menu",
        "GuiGraphicsExtractor.labels", "GuiGraphicsExtractor.fills", "GuiGraphicsExtractor.clips", "GuiGraphicsExtractor.checksum",
        "Hud.ticks", "KeyMapping.simulated", "KeyMapping.down", "Minecraft.localServer", "Minecraft.server", "IntegratedServer.published", "Minecraft.tasks", "Minecraft.input", "Minecraft.window", "Minecraft.stops",
        "ClientLevel.time", "ClientLevel.rain", "ClientLevel.state", "MultiPlayerGameMode.writes", "Particle.size",
        "SingleQuadParticle.quad", "SingleQuadParticle.r", "SingleQuadParticle.g", "SingleQuadParticle.b", "TextureManager.released",
        "SoundManager.stopped", "SoundManager.listener", "Entity.removed", "Entity.uuid", "Entity.x", "ItemStack.value",
        "BlockState.<init>", "Objective.<init>", "Objective.board", "Objective.name", "Objective.displayName", "Scoreboard.scores");

    private void check(ClassNode fake, String name, String desc, int access, boolean method) {
        if ((access & Opcodes.ACC_PUBLIC) == 0 || name.startsWith("luancher$") || name.equals("<init>") && desc.equals("()V")) return;
        String id = fake.name.substring(fake.name.lastIndexOf('/') + 1) + "." + name;
        if (FIXTURE.contains(id) || id.equals("ItemStack.<init>") && desc.equals("(I)V")) return;
        if ((fake.access & Opcodes.ACC_RECORD) != 0 && Set.of("hashCode", "toString", "equals").contains(name)) return;
        // Anonymous particle types and score entries implement real game contracts. The numeric
        // class suffix depends on source order and is not a stable type in the game jar.
        boolean anonymous = fake.name.matches(".*\\$\\d+$");
        Integer original = anonymous ? null : find(real(fake.name), name, desc, method);
        if (anonymous) {
            original = find(real(fake.superName), name, desc, method);
            for (String parent : fake.interfaces) if (original == null) original = find(real(parent), name, desc, method);
        }
        if (original == null || ((access ^ original) & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) != 0) {
            throw new AssertionError("Incompatible game double: " + id + desc + " access=" + original);
        } else if (method) methods++; else fields++;
    }

    /** Keep assumptions used by runtime assertions pinned to the original client, not only to our doubles. */
    private void behavior(String type, String method, String... members) {
        String path = (type.startsWith("com/") ? "" : "net/minecraft/") + type;
        var node = new ClassNode();
        new ClassReader(MixinChecks.read(game, path + ".class")).accept(node, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        var missing = new HashSet<>(List.of(members));
        for (var m : node.methods) if (m.name.equals(method)) for (var op : m.instructions) {
            if (op instanceof MethodInsnNode call) missing.remove(call.name);
            if (op instanceof FieldInsnNode field) missing.remove(field.name);
            if (op instanceof LdcInsnNode constant) missing.remove(String.valueOf(constant.cst));
        }
        require(missing.isEmpty(), "Recheck behavior of " + type + "." + method + " missing " + missing);
    }

    private void behaviors() {
        behavior("client/Minecraft", "hasSingleplayerServer", "isLocalServer", "singleplayerServer");
        behavior("client/server/IntegratedServer", "isPublished", "multiplayerScope", "OFF");
        behavior("world/level/Level", "getBlockState", "VOID_AIR", "defaultBlockState");
        behavior("world/level/Level", "setBlock", "isInValidBounds", "setBlockState");
        behavior("world/entity/Entity", "snapTo", "setYRot", "setXRot", "setOldPosAndRot");
        behavior("world/entity/Entity", "setXRot", "clamp", "isFinite", "360.0");
        behavior("world/entity/player/Inventory", "getContainerSize", "items", "EQUIPMENT_SLOT_MAPPING", "size");
        behavior("world/entity/player/Inventory", "getItem", "EMPTY", "EQUIPMENT_SLOT_MAPPING");
        behavior("world/entity/player/Inventory", "setSelectedSlot", "isHotbarSlot", "selected");
        behavior("world/item/ItemStack", "matches", "getCount", "isSameItemSameComponents");
        behavior("world/item/ItemStack", "copy", "EMPTY", "isEmpty", "copy");
        behavior("world/entity/LivingEntity", "addEffect", "update", "put");
        behavior("client/multiplayer/ClientPacketListener", "handleUpdateMobEffect", "forceAddEffect");
        behavior("world/scores/Scoreboard", "removeObjective", "getDisplayObjective", "setDisplayObjective");
        behavior("client/particle/Particle", "scale", "0.2", "setSize");
        behavior("client/particle/SingleQuadParticle", "scale", "quadSize", "scale");
        behavior("client/sounds/SoundEngine", "isActive", "instanceToChannel", "loaded");
        behavior("com/mojang/blaze3d/platform/TextInputManager", "stopTextInput", "owner", "stopTextInput");
    }

    static void verify() throws Exception {
        Path root = Path.of(System.getProperty("checks.doubles"));
        try (var jar = new ZipFile(System.getProperty("checks.game")); var files = Files.walk(root)) {
            var audit = new DoubleChecks(jar);
            audit.behaviors();
            int types = 0;
            for (var path : files.filter(p -> p.toString().endsWith(".class")).toList()) {
                var fake = MixinChecks.node(Files.readAllBytes(path));
                if (!fake.name.startsWith("net/") && !fake.name.startsWith("com/mojang/")) continue;
                if (!fake.name.matches(".*\\$\\d+$")) require(audit.real(fake.name) != null, "Unknown double: " + fake.name);
                types++;
                for (var f : fake.fields) audit.check(fake, f.name, f.desc, f.access, false);
                for (var m : fake.methods) audit.check(fake, m.name, m.desc, m.access, true);
            }
            require(types >= 48, "Missing test doubles");
            System.out.printf("Double contracts: %d classes, %d fields, %d methods%n", types, audit.fields, audit.methods);
        }
    }
}
