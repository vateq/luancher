package dev.luancher.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.fabricmc.loader.impl.metadata.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;

/** Standalone bytecode provider for Fabric's real Knot Mixin service. Never boot a game provider or load an entrypoint. */
public final class MixinChecks extends FabricLauncherBase {
    private final ZipFile mod, game;
    private final Map<String, Set<String>> targets = new TreeMap<>();
    private final Set<String> mixins = new HashSet<>();

    private MixinChecks(ZipFile mod, ZipFile game) {
        this.mod = mod;
        this.game = game;
        setProperties(new HashMap<>());
    }

    public static void main(String[] args) throws Exception {
        try (var mod = new ZipFile(args[0]); var game = new ZipFile(args[1])) {
            new MixinChecks(mod, game).check(args);
        }
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    static byte[] read(ZipFile zip, String path) {
        var entry = zip.getEntry(path);
        require(entry != null, path + " missing from " + zip.getName());
        try (var stream = zip.getInputStream(entry)) { return stream.readAllBytes(); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    static JsonObject json(ZipFile zip, String path) {
        return JsonParser.parseString(new String(read(zip, path), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static ClassNode node(byte[] bytes) {
        var node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
        return node;
    }

    static Object value(AnnotationNode annotation, String key) {
        if (annotation.values != null) for (int i = 0; i < annotation.values.size(); i += 2)
            if (key.equals(annotation.values.get(i))) return annotation.values.get(i + 1);
        return List.of();
    }

    private void check(String[] args) throws Exception {
        require(json(game, "version.json").get("id").getAsString().equals(args[2]), "Wrong Minecraft client version");
        var metadata = ModMetadataParser.parseMetadata(new ByteArrayInputStream(read(mod, "fabric.mod.json")),
            mod.getName(), List.of(), new VersionOverrides(), new DependencyOverrides(Path.of("offline-config")), true);
        require(metadata.getId().equals("luancher_lua"), "Wrong mod ID");
        require(metadata.getVersion().getFriendlyString().equals(args[5]), "Wrong mod version in built JAR");
        require(metadata.loadsInEnvironment(EnvType.CLIENT) && !metadata.loadsInEnvironment(EnvType.SERVER), "Expected client mod");
        var versions = Map.of("minecraft", args[2], "fabricloader", args[3], "fabric-api", args[4], "java", System.getProperty("java.version"));
        // Compare predicates with actual classpath mod metadata, not just requested Gradle versions.
        var installed = new HashMap<String, String>();
        for (var url : Collections.list(getTargetClassLoader().getResources("fabric.mod.json"))) {
            try (var in = new InputStreamReader(url.openStream(), StandardCharsets.UTF_8)) {
                var info = JsonParser.parseReader(in).getAsJsonObject();
                String id = info.get("id").getAsString();
                if (id.equals("fabricloader") || id.equals("fabric-api"))
                    installed.put(id, info.get("version").getAsString());
            }
        }
        for (String id : List.of("fabricloader", "fabric-api"))
            require(versions.get(id).equals(installed.get(id)), "Wrong runtime version for " + id + ": " + installed);
        var required = new HashSet<String>();
        for (var dep : metadata.getDependencies()) {
            String id = dep.getModId();
            boolean matches = versions.containsKey(id) && dep.matches(Version.parse(versions.get(id)));
            if (dep.getKind() == ModDependency.Kind.DEPENDS) {
                require(matches, "Unsatisfied dependency " + dep);
                required.add(id);
            } else if (dep.getKind() == ModDependency.Kind.BREAKS) require(!matches, "Conflicting dependency " + dep);
        }
        require(required.containsAll(List.of("minecraft", "fabricloader", "fabric-api")), "Missing dependency in fabric.mod.json");
        for (var nested : metadata.getJars()) require(mod.getEntry(nested.getFile()) != null, "Missing " + nested.getFile());
        require(!metadata.getEntrypoints("client").isEmpty(), "Missing client entrypoint");
        for (String key : metadata.getEntrypointKeys()) for (var entry : metadata.getEntrypoints(key)) {
            var init = node(read(mod, entry.getValue().replace('.', '/') + ".class"));
            require(key.equals("client") && init.interfaces.contains("net/fabricmc/api/ClientModInitializer")
                && init.methods.stream().anyMatch(m -> m.name.equals("onInitializeClient") && m.desc.equals("()V") && (m.access & 9) == 1)
                && init.methods.stream().anyMatch(m -> m.name.equals("<init>") && m.desc.equals("()V") && (m.access & 1) != 0),
                "Invalid client entrypoint " + entry.getValue());
        }
        AccessChecks.verify(mod, game, metadata.getClassTweaker());
        System.out.println("Fabric metadata checked: " + metadata.getId() + " " + required);

        StartupChecks.verify(mod);
        MixinBootstrap.init();
        MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        MixinExtrasBootstrap.init();
        if (Boolean.getBoolean("checks.fabricHooks")) HookChecks.addFabricConfigs();
        var configs = metadata.getMixinConfigs(EnvType.CLIENT);
        require(configs.contains("luancher.mixins.json"), "Missing mixin configuration");
        for (String config : configs) {
            var cfg = json(mod, config);
            require(cfg.get("required").getAsBoolean() && cfg.getAsJsonObject("injectors").get("defaultRequire").getAsInt() == 1,
                "Unexpected injection requirements in " + config);
            for (String kind : List.of("client", "mixins")) if (cfg.has(kind))
                for (var name : cfg.getAsJsonArray(kind)) collect(cfg.get("package").getAsString() + "." + name.getAsString());
            Mixins.addConfiguration(config);
        }
        require(!targets.isEmpty(), "No mixin targets");
        finishMixinBootstrapping();
        var env = MixinEnvironment.getCurrentEnvironment();
        var transformer = (IMixinTransformer) env.getActiveTransformer();
        require(transformer != null && env.getOption(MixinEnvironment.Option.DEBUG_INJECTORS), "Mixin injection checks disabled");
        HookChecks hooks = new HookChecks();
        for (var target : targets.entrySet()) {
            String name = target.getKey();
            try {
                byte[] original = read(game, name.replace('.', '/') + ".class");
                byte[] result = transformer.transformClass(env, name, original);
                if (name.equals("net.minecraft.client.multiplayer.MultiPlayerGameMode")) checkModeWrites(result);
                hooks.inspect(mod, result);
                var transformed = node(result);
                var missing = new TreeSet<>(target.getValue());
                for (var method : transformed.methods) if (method.visibleAnnotations != null)
                    for (var a : method.visibleAnnotations)
                        if (a.desc.endsWith("/MixinMerged;")) missing.remove(value(a, "mixin"));
                for (String itf : transformed.interfaces) missing.remove(itf.replace('/', '.'));
                require(missing.isEmpty(), "Not applied: " + missing);
            } catch (Throwable ex) {
                throw new AssertionError("Mixin check failed on " + name + " from " + target.getValue(), ex);
            }
        }
        hooks.finish();
        System.out.println("Knot transformations passed: " + mixins.size() + " mixins on " + targets.size() + " Minecraft classes");
    }

    /** Link vanilla's authoritative writes to the actual injected handlers, including same-mode updates. */
    private void checkModeWrites(byte[] transformed) {
        var mode = new ClassNode();
        new ClassReader(transformed).accept(mode, ClassReader.SKIP_FRAMES);
        var handlers = new HashSet<String>();
        for (var method : mode.methods) for (var insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals("dev/luancher/mod/Ghost")
                && call.name.equals("onModeWrite")) handlers.add(method.name + method.desc);
        }
        var protectedWrites = new HashSet<String>();
        for (var method : mode.methods) if (method.name.equals("setLocalMode")) {
            for (var insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(mode.name)
                    && handlers.contains(call.name + call.desc)) protectedWrites.add(method.desc);
            }
        }
        var listener = new ClassNode();
        new ClassReader(read(game, "net/minecraft/client/multiplayer/ClientPacketListener.class"))
            .accept(listener, ClassReader.SKIP_FRAMES);
        var expected = new HashSet<>(List.of("handleLogin", "handleRespawn", "handleGameEvent"));
        for (var method : listener.methods) for (var insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(mode.name) && call.name.equals("setLocalMode")) {
                require(protectedWrites.contains(call.desc), "Unobserved mode update from " + method.name + call.desc);
                expected.remove(method.name);
            }
        }
        require(expected.isEmpty() && protectedWrites.size() == 2, "Check server mode updates: " + expected);
    }

    private void collect(String name) {
        require(mixins.add(name), "Repeated mixin " + name);
        var mixin = node(read(mod, name.replace('.', '/') + ".class"));
        var a = mixin.invisibleAnnotations.stream().filter(x -> x.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing @Mixin on " + name));
        var names = new HashSet<String>();
        for (var t : (List<?>) value(a, "value")) names.add(((Type) t).getClassName());
        for (var t : (List<?>) value(a, "targets")) names.add(t.toString().replace('/', '.'));
        require(!names.isEmpty(), "No targets on " + name);
        for (String target : names) targets.computeIfAbsent(target, k -> new TreeSet<>()).add(name);
    }

    @Override public EnvType getEnvironmentType() { return EnvType.CLIENT; }
    @Override public ClassLoader getTargetClassLoader() { return getClass().getClassLoader(); }
    @Override public InputStream getResourceAsStream(String path) { return getTargetClassLoader().getResourceAsStream(path); }
    @Override public byte[] getClassByteArray(String name, boolean transform) throws IOException {
        String path = name.replace('.', '/') + ".class";
        if (path.startsWith("net/minecraft/") || path.startsWith("com/mojang/blaze3d/"))
            return game.getEntry(path) == null ? null : read(game, path);
        try (var in = getResourceAsStream(path)) { return in == null ? null : in.readAllBytes(); }
    }
    @Override public boolean isClassLoaded(String name) { return false; }
    @Override public Class<?> loadIntoTarget(String name) throws ClassNotFoundException {
        return Class.forName(name, false, getTargetClassLoader());
    }
    @Override public List<Path> getClassPath() { return List.of(Path.of(mod.getName()), Path.of(game.getName())); }
    @Override public String getEntrypoint() { throw new UnsupportedOperationException(); }
    @Override public Manifest getManifest(Path origin) { return null; }
    @Override public void addToClassPath(Path path, String... prefixes) { throw new UnsupportedOperationException(); }
    @Override public void setAllowedPrefixes(Path path, String... prefixes) { throw new UnsupportedOperationException(); }
    @Override public void setValidParentClassPath(Collection<Path> paths) { throw new UnsupportedOperationException(); }
}
