package com.mojang.blaze3d.platform;

/** A data-only subset of the 26.3 keyboard and mouse tables. Never load the native input backend. */
public final class InputConstants {
    public static final class Key {
        private final Type type;
        private final int value;
        private Key(Type type, int value) { this.type = type; this.value = value; }
        public int getValue() { return value; }
        public Type getType() { return type; }
    }

    public enum Type {
        KEYBOARD, MOUSE;
        private final java.util.Map<Integer, Key> keys = new java.util.HashMap<>();
        public Key getOrCreate(int code) { return keys.computeIfAbsent(code, k -> new Key(this, k)); }
    }

    public static Key getKey(String key) {
        return switch (key) {
            case "key.keyboard.space" -> Type.KEYBOARD.getOrCreate(32);
            case "key.mouse.left" -> Type.MOUSE.getOrCreate(1);
            case "key.mouse.middle" -> Type.MOUSE.getOrCreate(2);
            case "key.mouse.right" -> Type.MOUSE.getOrCreate(3);
            default -> {
                if (key.startsWith("key.mouse.")) yield Type.MOUSE.getOrCreate(Integer.parseInt(key.substring(10)));
                throw new IllegalArgumentException("Unrepresented key " + key);
            }
        };
    }
}
