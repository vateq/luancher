package dev.luancher.mod;

import java.util.LinkedHashMap;

/** Last writer wins. A successful write becomes a baseline without keeping the Lua VM alive. */
final class LocalLayers<T> {
    private final LinkedHashMap<LuaScript, T> writes = new LinkedHashMap<>();

    T put(LuaScript owner, T value) {
        writes.putLast(owner, value);
        return value;
    }

    T by(LuaScript owner) { return writes.get(owner); }
    T get(T fallback) { return writes.isEmpty() ? fallback : writes.lastEntry().getValue(); }
    boolean empty() { return writes.isEmpty(); }
    boolean hasPending() { return writes.size() > 1 || (!empty() && writes.firstEntry().getKey() != null); }
    void clear() { writes.clear(); }

    // Save dynamic state (for example a moving camera) before another execution takes over.
    void update(T value) {
        if (!empty()) writes.put(writes.lastEntry().getKey(), value);
    }

    /** True when the caller must restore the now-visible value. A null owner means global Clear. */
    boolean end(LuaScript owner, boolean success) {
        if (empty()) return false;
        if (owner == null) { clear(); return true; }
        if (success) {
            LuaScript.preserve(writes, owner);
            return false;
        }
        boolean visible = writes.lastEntry().getKey() == owner;
        writes.remove(owner);
        return visible;
    }
}
