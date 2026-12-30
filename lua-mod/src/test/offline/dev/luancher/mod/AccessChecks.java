package dev.luancher.mod;

import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweakerReader;
import net.fabricmc.loader.impl.lib.classtweaker.api.visitor.AccessWidenerVisitor;
import net.fabricmc.loader.impl.lib.classtweaker.api.visitor.ClassTweakerVisitor;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;

import static dev.luancher.mod.MixinChecks.*;

/** Validate member names and descriptors as well as Fabric's own syntax and namespace checks. */
final class AccessChecks {
    static void verify(ZipFile mod, ZipFile game, String path) {
        mod.stream().map(e -> e.getName()).filter(n -> n.endsWith(".accesswidener") || n.endsWith(".classtweaker") || n.endsWith(".aw"))
            .forEach(n -> require(n.equals(path), "Undeclared access widener: " + n));
        if (path != null) validate(game, read(mod, path));
        // Exercise the visitor even if this build has no access widener.
        String fixture = "accessWidener v2 official\naccessible class net/minecraft/client/Minecraft\n"
            + "accessible field net/minecraft/client/Minecraft player Lnet/minecraft/client/player/LocalPlayer;\n"
            + "accessible method net/minecraft/client/Minecraft tick ()V\n";
        validate(game, fixture.getBytes(StandardCharsets.UTF_8));
        try {
            validate(game, fixture.replace("tick ()V", "tick ()I").getBytes(StandardCharsets.UTF_8));
        } catch (AssertionError expected) {
            require(expected.getMessage().contains("tick()I"), "Unexpected rejection: " + expected);
            System.out.println("Access widener: " + (path == null ? "none declared" : path) + ", positive and negative checks passed");
            return;
        }
        throw new AssertionError("Wrong method descriptor accepted");
    }

    private static void validate(ZipFile game, byte[] bytes) {
        ClassTweakerReader.create(new ClassTweakerVisitor() {
            @Override public AccessWidenerVisitor visitAccessWidener(String owner) {
                var target = node(read(game, owner + ".class"));
                return new AccessWidenerVisitor() {
                    @Override public void visitMethod(String name, String desc, AccessType type, boolean transitive) {
                        require(target.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc)),
                            "Unknown method " + owner + "." + name + desc);
                    }
                    @Override public void visitField(String name, String desc, AccessType type, boolean transitive) {
                        require(target.fields.stream().anyMatch(f -> f.name.equals(name) && f.desc.equals(desc)),
                            "Unknown field " + owner + "." + name + ":" + desc);
                    }
                };
            }
        }).read(bytes, "official");
    }
}
