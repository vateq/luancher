package dev.luancher.mod;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * JavaService: compiles Java source at runtime (the JDK compiler of the game's Java) and runs it inside the game,
 * with Minecraft, Fabric and every mod on the classpath. Full Java access: only run code you trust.
 *
 * A snippet is the body of {@code static Object run(Object[] args)} with {@code mc} (Minecraft), {@code player}
 * (LocalPlayer, may be null) and {@code args} ready; {@code import} lines at the top are allowed. A source that
 * declares a top-level class is compiled as it is, and its {@code public static run(...)} (or {@code main}) is called.
 */
final class JavaExec {
    private JavaExec() {}

    private static final Gson GSON = new Gson();
    private static final AtomicInteger COUNTER = new AtomicInteger();
    record Compiled(Method method, int lineOffset) {}

    /** A generated class may keep a client world in one of its static fields. Never share loaders across VMs. */
    static final class Code {
        final Map<String, Compiled> cache = new HashMap<>();
        final Map<Integer, Compiled> handles = new HashMap<>();

        int retain(Compiled value) {
            if (handles.size() >= 1024) throw new IllegalStateException("JavaService: limit of 1024 compiled handles per execution");
            int id = COUNTER.incrementAndGet();
            handles.put(id, value);
            return id;
        }
    }

    static Code code(LuaScript owner) {
        if (owner.javaCode == null) owner.javaCode = new Code();
        return owner.javaCode;
    }
    private static String classpath;

    private static final String IMPORTS = String.join("\n",
        "import java.util.*;",
        "import java.util.function.*;",
        "import java.util.stream.*;",
        "import net.minecraft.client.Minecraft;",
        "import net.minecraft.client.player.LocalPlayer;",
        "import net.minecraft.core.BlockPos;",
        "import net.minecraft.network.chat.Component;",
        "import net.minecraft.world.entity.Entity;",
        "import net.minecraft.world.entity.LivingEntity;",
        "import net.minecraft.world.entity.player.Player;",
        "import net.minecraft.world.item.ItemStack;",
        "import net.minecraft.world.level.block.state.BlockState;",
        "import net.minecraft.world.phys.Vec3;");

    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?[\\w.]+(\\.\\*)?\\s*;\\s*$");
    private static final Pattern CLASS = Pattern.compile("(?m)^\\s*(public\\s+)?(final\\s+)?(class|record|interface|enum)\\s+(\\w+)");

    static void register(Map<String, LuaApi.Native> n) {
        // javaRun(code, argsJson) -> result
        n.put("javaRun", (sc, l) -> timed(sc, () -> of(call(method(code(sc), str(l, 1)), args(l, 2)))));
        // javaCompile(code) -> id (compile once, call many times)
        n.put("javaCompile", (sc, l) -> timed(sc, () -> {
            Code code = code(sc);
            return of((double) code.retain(method(code, str(l, 1))));
        }));
        n.put("javaCall", (sc, l) -> {
            Compiled m = code(sc).handles.get((int) l.toNumber(1));
            if (m == null) throw new IllegalArgumentException("This compiled Java code is gone");
            return timed(sc, () -> of(call(m, args(l, 2))));
        });
        n.put("javaAvailable", (sc, l) -> of(ToolProvider.getSystemJavaCompiler() != null));
    }

    private static Object[] timed(LuaScript sc, java.util.function.Supplier<Object[]> f) {
        long t0 = System.nanoTime();
        try { return f.get(); } finally { if (sc != null) sc.excludeFromBudget(System.nanoTime() - t0); }
    }

    private static Object[] args(party.iroiro.luajava.Lua l, int i) {
        if (l.isNoneOrNil(i)) return new Object[0];
        Object[] a = GSON.fromJson(str(l, i), Object[].class);
        return a == null ? new Object[0] : a;
    }

    private static Object call(Compiled compiled, Object[] args) {
        Method m = compiled.method;
        try {
            Object r = m.getParameterCount() == 0 ? m.invoke(null) : m.invoke(null, (Object) args);
            return PacketSpy.toLua(r, 0);
        } catch (InvocationTargetException e) {
            Throwable t = e.getCause();
            StringBuilder sb = new StringBuilder("Java: ").append(t);
            for (StackTraceElement st : t.getStackTrace()) {
                if (st.getClassName().startsWith("luancher.java.")) { sb.append(" (line ").append(st.getLineNumber() - compiled.lineOffset).append(")"); break; }
            }
            throw new IllegalStateException(sb.toString());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Java: " + e);
        }
    }

    /** Compiles the source in the calling VM's cache. */
    private static synchronized Compiled method(Code scope, String code) {
        Compiled cached = scope.cache.get(code);
        if (cached != null) return cached;
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) throw new IllegalStateException("This Java has no compiler (jdk.compiler). Use the Java that Luancher installs");
        String pkg = "luancher.java.s" + COUNTER.incrementAndGet();
        String source;
        String className;
        int offset;
        Matcher cm = CLASS.matcher(code);
        if (cm.find()) {
            className = cm.group(4);
            source = "package " + pkg + ";\n" + IMPORTS + "\n" + code;
            offset = 1 + IMPORTS.split("\n").length;
        } else {
            StringBuilder imports = new StringBuilder();
            StringBuilder body = new StringBuilder();
            int importLines = 0;
            boolean head = true;
            for (String line : code.split("\n", -1)) {
                if (head && (IMPORT.matcher(line).matches() || line.isBlank())) { imports.append(line).append('\n'); importLines++; continue; }
                head = false;
                body.append(line).append('\n');
            }
            className = "Snippet";
            String before = "package " + pkg + ";\n" + IMPORTS + "\n" + imports
                + "public final class Snippet {\n"
                + "  public static Object run(Object[] args) throws Throwable {\n"
                + "    Minecraft mc = Minecraft.getInstance();\n"
                + "    LocalPlayer player = mc.player;\n"
                + "    if (true) {\n";
            source = before + body + "    }\n    return null;\n  }\n}\n";
            offset = (int) before.chars().filter(c -> c == '\n').count() - importLines;
        }
        String fqcn = pkg + "." + className;

        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        StandardJavaFileManager std = javac.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8);
        Map<String, ByteArrayOutputStream> out = new HashMap<>();
        JavaFileManager fm = new ForwardingJavaFileManager<>(std) {
            @Override
            public JavaFileObject getJavaFileForOutput(Location loc, String name, JavaFileObject.Kind kind, FileObject sibling) {
                return new SimpleJavaFileObject(URI.create("mem:///" + name.replace('.', '/') + kind.extension), kind) {
                    @Override public OutputStream openOutputStream() { ByteArrayOutputStream b = new ByteArrayOutputStream(); out.put(name, b); return b; }
                };
            }
        };
        JavaFileObject src = new SimpleJavaFileObject(URI.create("string:///" + fqcn.replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignore) { return source; }
        };
        List<String> opts = List.of("-classpath", classpath(), "-proc:none", "-nowarn", "-g", "-encoding", "UTF-8");
        boolean ok;
        try (fm) {
            ok = javac.getTask(null, fm, diags, opts, null, List.of(src)).call();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Java: could not close compiler files", ex);
        }
        if (!ok) {
            StringBuilder sb = new StringBuilder("Java compile error");
            int shown = 0;
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                if (shown++ == 4) { sb.append("\n..."); break; }
                sb.append("\n  line ").append(d.getLineNumber() - offset).append(": ").append(d.getMessage(Locale.ROOT));
            }
            throw new IllegalArgumentException(sb.toString());
        }
        ClassLoader parent = JavaExec.class.getClassLoader();
        ClassLoader loader = new ClassLoader(parent) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                ByteArrayOutputStream b = out.get(name);
                if (b == null) throw new ClassNotFoundException(name);
                byte[] bytes = b.toByteArray();
                return defineClass(name, bytes, 0, bytes.length);
            }
        };
        try {
            Class<?> c = loader.loadClass(fqcn);
            Method m = null;
            for (String name : new String[]{"run", "main"}) {
                for (Method x : c.getDeclaredMethods()) {
                    if (!x.getName().equals(name) || !Modifier.isStatic(x.getModifiers())) continue;
                    if (x.getParameterCount() == 0 || (x.getParameterCount() == 1 && x.getParameterTypes()[0].isArray())) { m = x; break; }
                }
                if (m != null) break;
            }
            if (m == null) throw new IllegalArgumentException("Java: class " + className + " needs a static run() or run(Object[] args) method");
            m.setAccessible(true);
            Compiled compiled = new Compiled(m, offset);
            if (scope.cache.size() >= 200) scope.cache.clear();
            scope.cache.put(code, compiled);
            return compiled;
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Java: " + e);
        }
    }

    /** The game's classpath plus every mod jar (Fabric API, Luancher, other mods). */
    private static String classpath() {
        if (classpath != null) return classpath;
        Set<String> cp = new LinkedHashSet<>();
        for (String p : System.getProperty("java.class.path", "").split(File.pathSeparator)) if (!p.isBlank()) cp.add(p);
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            try { for (Path p : mod.getOrigin().getPaths()) cp.add(p.toString()); } catch (Throwable ignored) {}
        }
        List<String> list = new ArrayList<>(cp);
        classpath = String.join(File.pathSeparator, list);
        return classpath;
    }
}
