package dev.luancher.mod;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import party.iroiro.luajava.Lua;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * ModService: the mods in this instance and calling their code. Any public class, method or field of any mod
 * (and of Minecraft and Fabric) can be reached by name with reflection. Java objects come back to Lua as handles
 * (numbers) that services.lua wraps in proxy tables, so `obj:getName()` calls the Java method getName().
 */
final class ModsApi {
    private ModsApi() {}

    private static final Gson GSON = new Gson();
    private static final Object FAIL = new Object();
    private static int nextId;
    private record Handle(LuaScript owner, Object value) {}

    /** Live Java objects handed to Lua. The oldest go when there are too many (scripts keep what they use). */
    private static final Map<Integer, Handle> HANDLES = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Handle> e) { return size() > 50_000; }
    };

    static void register(Map<String, LuaApi.Native> n) {
        n.put("modList", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (ModContainer c : FabricLoader.getInstance().getAllMods()) out.add(info(c.getMetadata()));
            out.sort((a, b) -> String.valueOf(((Map<?, ?>) a).get("id")).compareTo(String.valueOf(((Map<?, ?>) b).get("id"))));
            return of(out);
        });
        n.put("modInfo", (sc, l) -> of(FabricLoader.getInstance().getModContainer(str(l, 1)).map(c -> (Object) info(c.getMetadata())).orElse(null)));
        // modEntrypoints(key) -> handles of every mod's objects for that entrypoint (e.g. "client", "main", "modmenu")
        n.put("modEntrypoints", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (var c : FabricLoader.getInstance().getEntrypointContainers(str(l, 1), Object.class)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("mod", c.getProvider().getMetadata().getId());
                try { m.put("handle", handle(sc, c.getEntrypoint())); } catch (Throwable t) { m.put("error", String.valueOf(t)); }
                out.add(m);
            }
            return of(out);
        });
        // modClass(name) -> handle of the Class (for static calls)
        n.put("modClass", (sc, l) -> of(handle(sc, findClass(str(l, 1)))));
        // modCall(target, method, argsJson) -> tag, value, class. target: a handle, or a class name for a static call
        n.put("modCall", (sc, l) -> {
            Object target = target(sc, l, 1);
            String name = str(l, 2);
            Object[] args = args(l, 3);
            Class<?> cls = target instanceof Class<?> c ? c : target.getClass();
            Object self = target instanceof Class<?> ? null : target;
            List<Method> cands = new ArrayList<>();
            for (Method m : allMethods(cls)) if (m.getName().equals(name)) cands.add(m);
            if (target instanceof Class<?> && cands.isEmpty()) for (Method m : allMethods(Class.class)) if (m.getName().equals(name)) { cands.add(m); self = target; }
            if (cands.isEmpty()) throw new IllegalArgumentException("ModService: " + cls.getName() + " has no method " + name);
            return result(sc, invoke(sc, cands, self, args, cls.getName() + "." + name));
        });
        // modNew(className, argsJson)
        n.put("modNew", (sc, l) -> {
            Class<?> cls = findClass(str(l, 1));
            List<Constructor<?>> cands = new ArrayList<>(List.of(cls.getConstructors()));
            for (Constructor<?> c : cls.getDeclaredConstructors()) if (!cands.contains(c)) cands.add(c);
            return result(sc, invoke(sc, cands, null, args(l, 2), "new " + cls.getName()));
        });
        // modGet(target, field) / modSet(target, field, valueJson)
        n.put("modGet", (sc, l) -> {
            Object target = target(sc, l, 1);
            Field f = field(target, str(l, 2));
            try { return result(sc, f.get(Modifier.isStatic(f.getModifiers()) ? null : target)); }
            catch (IllegalAccessException e) { throw new IllegalStateException("ModService: " + e.getMessage()); }
        });
        n.put("modSet", (sc, l) -> {
            Object target = target(sc, l, 1);
            Field f = field(target, str(l, 2));
            Object[] v = args(l, 3);
            Object val = convert(sc, v.length > 0 ? v[0] : null, f.getType());
            if (val == FAIL) throw new IllegalArgumentException("ModService: cannot put that value in " + f.getName() + " (" + f.getType().getSimpleName() + ")");
            try { f.set(Modifier.isStatic(f.getModifiers()) ? null : target, val); }
            catch (IllegalAccessException e) { throw new IllegalStateException("ModService: " + e.getMessage()); }
            return LuaApi.NONE;
        });
        // modObjInfo(handle) -> class name, toString
        n.put("modObjInfo", (sc, l) -> {
            Object o = target(sc, l, 1);
            return of(o instanceof Class<?> c ? c.getName() : o.getClass().getName(), String.valueOf(o), o instanceof Class<?>);
        });
        // modMembers(handle) -> list of {name, kind, type, static}
        n.put("modMembers", (sc, l) -> {
            Object o = target(sc, l, 1);
            Class<?> cls = o instanceof Class<?> c ? c : o.getClass();
            List<Object> out = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Method m : allMethods(cls)) {
                StringBuilder sig = new StringBuilder(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) sig.append(i > 0 ? ", " : "").append(ps[i].getSimpleName());
                sig.append(')');
                if (!seen.add("m" + sig)) continue;
                out.add(member(sig.toString(), "method", m.getReturnType().getSimpleName(), Modifier.isStatic(m.getModifiers())));
            }
            for (Field f : allFields(cls)) if (seen.add("f" + f.getName())) out.add(member(f.getName(), "field", f.getType().getSimpleName(), Modifier.isStatic(f.getModifiers())));
            return of(out);
        });
        // modItems(handle) -> handles/values of a List, Set, array or Map (Map: list of {key, value})
        n.put("modItems", (sc, l) -> {
            Object o = target(sc, l, 1);
            List<Object> out = new ArrayList<>();
            if (o instanceof Map<?, ?> m) {
                for (var e : m.entrySet()) {
                    Map<String, Object> kv = new LinkedHashMap<>();
                    kv.put("key", wrap(sc, e.getKey()));
                    kv.put("value", wrap(sc, e.getValue()));
                    out.add(kv);
                }
            } else if (o instanceof Iterable<?> it) {
                int i = 0;
                for (Object x : it) { if (i++ > 100_000) break; out.add(wrap(sc, x)); }
            } else if (o.getClass().isArray()) {
                for (int i = 0, len = Array.getLength(o); i < len; i++) out.add(wrap(sc, Array.get(o, i)));
            } else {
                throw new IllegalArgumentException("ModService: " + o.getClass().getSimpleName() + " is not a list, array or map");
            }
            return of(out);
        });
        n.put("modRelease", (sc, l) -> {
            int id = (int) l.toNumber(1);
            if (lookup(sc, id) != null) HANDLES.remove(id);
            return LuaApi.NONE;
        });
    }

    private static Map<String, Object> member(String name, String kind, String type, boolean isStatic) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("kind", kind);
        m.put("type", type);
        m.put("static", isStatic);
        return m;
    }

    private static Map<String, Object> info(ModMetadata md) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", md.getId());
        m.put("name", md.getName());
        m.put("version", md.getVersion().getFriendlyString());
        m.put("description", md.getDescription());
        List<Object> authors = new ArrayList<>();
        md.getAuthors().forEach(a -> authors.add(a.getName()));
        m.put("authors", authors);
        m.put("environment", md.getEnvironment().name().toLowerCase(java.util.Locale.ROOT));
        return m;
    }

    // ------------------------------------------------------------------ handles and values

    static void release(LuaScript owner) {
        if (owner == null) HANDLES.clear();
        else if (owner.hasModHandles) {
            HANDLES.values().removeIf(h -> h.owner == owner);
            owner.hasModHandles = false;
        }
    }

    private static Object lookup(LuaScript owner, int id) {
        Handle h = HANDLES.get(id);
        return h != null && h.owner == owner ? h.value : null;
    }

    private static int handle(LuaScript sc, Object o) {
        int id = ++nextId;
        sc.hasModHandles = true;
        HANDLES.put(id, new Handle(sc, o));
        return id;
    }

    private static Object target(LuaScript sc, Lua l, int i) {
        if (l.isNumber(i)) {
            Object o = lookup(sc, (int) l.toNumber(i));
            if (o == null) throw new IllegalArgumentException("ModService: this Java object is gone");
            return o;
        }
        return findClass(str(l, i));
    }

    static Class<?> findClass(String name) {
        String n = name.trim();
        try {
            return Class.forName(n, false, ModsApi.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            // Nested classes written with a dot: a.b.Outer.Inner -> a.b.Outer$Inner
            int dot = n.lastIndexOf('.');
            if (dot > 0) {
                try { return findClass(n.substring(0, dot) + "$" + n.substring(dot + 1)); } catch (IllegalArgumentException ignored) { }
            }
            throw new IllegalArgumentException("ModService: no class " + name);
        }
    }

    /** A value Lua can hold directly, or a handle table {__h = id, __c = class}. */
    private static Object wrap(LuaScript sc, Object o) {
        if (o == null) return null;
        if (o instanceof Character c) return String.valueOf(c);
        if (o instanceof String || o instanceof Boolean || o instanceof Number) return o instanceof Number num && !(o instanceof Integer || o instanceof Long) ? num.doubleValue() : o;
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("__h", handle(sc, o));
        h.put("__c", o instanceof Class<?> c ? c.getName() : o.getClass().getName());
        return h;
    }

    /** tag "v" + value, or tag "h" + handle + class name. Enums come back as handles too; their name is in toString. */
    private static Object[] result(LuaScript sc, Object o) {
        if (o == null) return of("v", null);
        if (o instanceof Character c) return of("v", String.valueOf(c));
        if (o instanceof String || o instanceof Boolean || o instanceof Number) return of("v", o instanceof Number num && !(o instanceof Integer || o instanceof Long) ? num.doubleValue() : o);
        return of("h", handle(sc, o), o instanceof Class<?> c ? c.getName() : o.getClass().getName());
    }

    private static Object[] args(Lua l, int i) {
        if (l.isNoneOrNil(i)) return new Object[0];
        Object[] a = GSON.fromJson(str(l, i), Object[].class);
        return a == null ? new Object[0] : a;
    }

    /** Converts a value from Lua (JSON: Double, String, Boolean, null, Map, List) to the Java type, or FAIL. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object convert(LuaScript sc, Object v, Class<?> t) {
        if (v instanceof Map<?, ?> m && m.containsKey("__h")) {
            Object o = m.get("__h") instanceof Number id ? lookup(sc, id.intValue()) : null;
            if (o == null) return FAIL;
            return wrapperOf(t).isInstance(o) ? o : FAIL;
        }
        if (v == null) return t.isPrimitive() ? FAIL : null;
        Class<?> w = wrapperOf(t);
        if (v instanceof Double d) {
            if (w == Integer.class) return d.intValue();
            if (w == Long.class) return d.longValue();
            if (w == Double.class || w == Object.class || w == Number.class) return w == Object.class && d == Math.floor(d) && Math.abs(d) < 1e9 ? (Object) d.intValue() : d;
            if (w == Float.class) return d.floatValue();
            if (w == Short.class) return d.shortValue();
            if (w == Byte.class) return d.byteValue();
            return FAIL;
        }
        if (v instanceof String s) {
            if (w == String.class || w == Object.class || w == CharSequence.class) return s;
            if (w == Character.class && s.length() == 1) return s.charAt(0);
            if (t.isEnum()) {
                for (Object c : t.getEnumConstants()) if (((Enum<?>) c).name().equalsIgnoreCase(s)) return c;
                return FAIL;
            }
            if (t == Class.class) { try { return findClass(s); } catch (Exception e) { return FAIL; } }
            return FAIL;
        }
        if (v instanceof Boolean b) return w == Boolean.class || w == Object.class ? b : FAIL;
        if (v instanceof List<?> list) {
            if (t.isArray()) {
                Object arr = Array.newInstance(t.getComponentType(), list.size());
                for (int i = 0; i < list.size(); i++) {
                    Object c = convert(sc, list.get(i), t.getComponentType());
                    if (c == FAIL) return FAIL;
                    Array.set(arr, i, c);
                }
                return arr;
            }
            if (t.isAssignableFrom(ArrayList.class)) {
                List out = new ArrayList();
                for (Object x : list) { Object c = convert(sc, x, Object.class); if (c == FAIL) return FAIL; out.add(c); }
                return out;
            }
            return FAIL;
        }
        if (v instanceof Map<?, ?> m && t.isAssignableFrom(LinkedHashMap.class)) {
            Map out = new LinkedHashMap();
            for (var e : m.entrySet()) { Object c = convert(sc, e.getValue(), Object.class); if (c == FAIL) return FAIL; out.put(e.getKey(), c); }
            return out;
        }
        return FAIL;
    }

    private static Class<?> wrapperOf(Class<?> t) {
        if (!t.isPrimitive()) return t;
        if (t == int.class) return Integer.class;
        if (t == long.class) return Long.class;
        if (t == double.class) return Double.class;
        if (t == float.class) return Float.class;
        if (t == boolean.class) return Boolean.class;
        if (t == short.class) return Short.class;
        if (t == byte.class) return Byte.class;
        if (t == char.class) return Character.class;
        return t;
    }

    /** Calls the first method or constructor whose parameters accept the arguments. */
    private static Object invoke(LuaScript sc, List<? extends Executable> cands, Object self, Object[] args, String what) {
        cands.sort((a, b) -> Integer.compare(score(a), score(b)));
        for (Executable ex : cands) {
            Class<?>[] ps = ex.getParameterTypes();
            Object[] conv;
            if (ex.isVarArgs() && args.length >= ps.length - 1) {
                conv = new Object[ps.length];
                boolean ok = true;
                for (int i = 0; i < ps.length - 1 && ok; i++) { conv[i] = convert(sc, args[i], ps[i]); ok = conv[i] != FAIL; }
                if (!ok) continue;
                Class<?> ct = ps[ps.length - 1].getComponentType();
                Object rest = Array.newInstance(ct, args.length - ps.length + 1);
                for (int i = ps.length - 1; i < args.length && ok; i++) {
                    Object c = convert(sc, args[i], ct);
                    ok = c != FAIL;
                    if (ok) Array.set(rest, i - ps.length + 1, c);
                }
                if (!ok) continue;
                conv[ps.length - 1] = rest;
            } else {
                if (ps.length != args.length) continue;
                conv = new Object[ps.length];
                boolean ok = true;
                for (int i = 0; i < ps.length && ok; i++) { conv[i] = convert(sc, args[i], ps[i]); ok = conv[i] != FAIL; }
                if (!ok) continue;
            }
            try {
                ex.setAccessible(true);
            } catch (RuntimeException ignored) { }
            try {
                if (ex instanceof Method m) {
                    if (!Modifier.isStatic(m.getModifiers()) && self == null) throw new IllegalArgumentException("ModService: " + what + " is not static: call it on an object");
                    return m.invoke(Modifier.isStatic(m.getModifiers()) ? null : self, conv);
                }
                return ((Constructor<?>) ex).newInstance(conv);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("ModService: " + what + " failed: " + e.getCause());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("ModService: " + what + ": " + e);
            }
        }
        throw new IllegalArgumentException("ModService: " + what + " does not take these " + args.length + " argument" + (args.length == 1 ? "" : "s"));
    }

    /** Public first, then more specific (fewer Object parameters). */
    private static int score(Executable e) {
        int s = Modifier.isPublic(e.getModifiers()) ? 0 : 100;
        for (Class<?> p : e.getParameterTypes()) if (p == Object.class) s++;
        return s;
    }

    private static List<Method> allMethods(Class<?> cls) {
        List<Method> out = new ArrayList<>(List.of(cls.getMethods()));
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) if (!out.contains(m)) out.add(m);
        }
        return out;
    }

    private static List<Field> allFields(Class<?> cls) {
        List<Field> out = new ArrayList<>();
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) out.addAll(List.of(c.getDeclaredFields()));
        return out;
    }

    private static Field field(Object target, String name) {
        Class<?> cls = target instanceof Class<?> c ? c : target.getClass();
        for (Field f : allFields(cls)) {
            if (f.getName().equals(name)) {
                try { f.setAccessible(true); } catch (RuntimeException ignored) { }
                return f;
            }
        }
        throw new IllegalArgumentException("ModService: " + cls.getName() + " has no field " + name);
    }

}
