package dev.luancher.mod;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;

import static dev.luancher.mod.MixinChecks.*;

/** Audit direct initialization and callback links in the real JAR without running the bridge or Fabric event bus. */
final class StartupChecks {
    private static final String PKG = "dev/luancher/mod/";

    static void verify(ZipFile jar) {
        Set<String> links = new HashSet<>();
        Set<String> phases = Set.of("onInitializeClient", "init", "startTick", "endTick");
        for (String name : List.of("LuancherMod", "ClientFeature", "ClientConfig", "LuaLog", "ScriptFiles", "ScriptManager", "ActionApi", "ExtraApi", "Overlay", "Bridge",
                "ModelRenderer", "WorldEvents", "ClientViewApi", "CameraMods", "PacketHooks", "SilentLook", "Events",
                "Items", "GameState", "EntityData", "LocalEffects", "ParticleEvents", "ModelImports", "DialogsApi",
                "Controls", "Swarm", "SelfTest", "Ui", "ServicesApi", "PlayerMods", "PacketSpy",
                "LuaScript", "LuaApi", "ModsApi", "Ghost", "WorldEdits", "FilesApi")) {
            ClassNode type = new ClassNode();
            new ClassReader(read(jar, PKG + name + ".class")).accept(type, ClassReader.SKIP_FRAMES);
            for (MethodNode m : type.methods) for (var insn : m.instructions) {
                if (m.name.equals("<clinit>")) {
                    if (insn instanceof MethodInsnNode call) {
                        require(!call.owner.equals("net/minecraft/client/Minecraft") &&
                            !call.owner.contains("KeyMapping$Category") && !call.owner.contains("/registries/")
                            && !call.owner.equals(PKG + "ClientConfig") && !call.name.equals("accentFromConfig"),
                            "Eager game access: " + name + " -> " + call.owner + "." + call.name);
                    }
                    if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC &&
                        (field.owner.contains("/registries/") || field.owner.endsWith("/Attributes")
                            || field.owner.endsWith("/DataComponents") || field.owner.endsWith("/Blocks")
                            || field.owner.endsWith("/Items"))) {
                        throw new AssertionError("Eager registry access: " + name + " -> " + field.owner + "." + field.name);
                    }
                }
                if (!phases.contains(m.name)) continue;
                if (insn instanceof MethodInsnNode call && call.owner.startsWith(PKG))
                    links.add(name + "." + m.name + " -> " + call.owner.substring(PKG.length()) + "." + call.name);
                if (insn instanceof InvokeDynamicInsnNode indy)
                    for (Object arg : indy.bsmArgs) if (arg instanceof Handle h && h.getOwner().startsWith(PKG))
                        links.add(name + "." + m.name + " -> " + h.getOwner().substring(PKG.length()) + "." + h.getName());
            }
        }
        for (String link : List.of("Ui.loadTheme", "ScriptManager.init", "ActionApi.init", "ExtraApi.init", "Overlay.init", "Bridge.start",
                "LuancherMod.endTick")) expect(links, "LuancherMod.onInitializeClient", link);
        for (String link : List.of("ModelRenderer.init", "WorldEvents.init", "ClientViewApi.init"))
            expect(links, "ScriptManager.init", link);
        expect(links, "ActionApi.init", "ActionApi.startTick");
        for (String link : List.of("ScriptManager.tick", "ServicesApi.tick", "SilentLook.tick", "Events.tick", "Swarm.tick", "SelfTest.tick"))
            expect(links, "LuancherMod.endTick", link);
        System.out.println("Startup links checked. No eager registry access in startup classes.");
    }

    private static void expect(Set<String> links, String from, String to) {
        require(links.contains(from + " -> " + to), "Startup link missing: " + from + " -> " + to);
    }
}
