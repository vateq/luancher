package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Client-side player modifications from PlayerService. Each modification remembers the script that set it
 * and is undone when that script stops. Attribute changes only affect the client's own movement prediction.
 */
public final class PlayerMods {
    private PlayerMods() {}

    private record Mod(LuaScript owner, double value) {}

    private static final Map<String, Mod> MODS = new HashMap<>();
    /** Original attribute base values, restored when a modification is removed. */
    private static final Map<String, Double> ORIGINAL = new HashMap<>();

    static final Map<String, Holder<Attribute>> ATTRIBUTES = Map.of(
        "speed", Attributes.MOVEMENT_SPEED,
        "step", Attributes.STEP_HEIGHT,
        "jump", Attributes.JUMP_STRENGTH,
        "gravity", Attributes.GRAVITY,
        "blockReach", Attributes.BLOCK_INTERACTION_RANGE,
        "entityReach", Attributes.ENTITY_INTERACTION_RANGE,
        "safeFall", Attributes.SAFE_FALL_DISTANCE
    );

    static void set(LuaScript owner, String key, double value) {
        LocalPlayer p = LuaApi.player();
        if (ATTRIBUTES.containsKey(key)) {
            AttributeInstance a = p.getAttribute(ATTRIBUTES.get(key));
            if (a == null) throw new IllegalStateException("The player has no attribute " + key);
            ORIGINAL.putIfAbsent(key, a.getBaseValue());
            double base = ORIGINAL.get(key);
            a.setBaseValue(key.equals("speed") ? base * value : value);
        }
        MODS.put(key, new Mod(owner, value));
        if (key.equals("fly")) applyFly(p, value != 0);
        if (key.equals("flySpeed")) p.getAbilities().setFlyingSpeed((float) (0.05 * value));
    }

    static void clear(String key) {
        Mod m = MODS.remove(key);
        if (m == null) return;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) { ORIGINAL.remove(key); return; }
        if (ATTRIBUTES.containsKey(key) && ORIGINAL.containsKey(key)) {
            AttributeInstance a = p.getAttribute(ATTRIBUTES.get(key));
            if (a != null) a.setBaseValue(ORIGINAL.remove(key));
        }
        if (key.equals("fly")) applyFly(p, false);
        if (key.equals("flySpeed")) p.getAbilities().setFlyingSpeed(0.05f);
    }

    static Double get(String key) {
        Mod m = MODS.get(key);
        return m == null ? null : m.value;
    }

    public static boolean noFall() { return on("noFall"); }

    /** For the mixins: a modification is set (any value). */
    public static boolean isSet(String key) { return MODS.containsKey(key); }

    /** For the mixins: a modification is on (value not 0). */
    public static boolean isOn(String key) { return on(key); }

    /** For the mixins: the value of a modification, or def when it is not set. */
    public static double value(String key, double def) {
        Mod m = MODS.get(key);
        return m == null ? def : m.value;
    }

    public static boolean criticals() { return on("criticals"); }

    static boolean on(String key) {
        Mod m = MODS.get(key);
        return m != null && m.value != 0;
    }

    private static void applyFly(LocalPlayer p, boolean on) {
        if (on) {
            p.getAbilities().mayfly = true;
            p.getAbilities().flying = true;
        } else if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = false;
            p.getAbilities().flying = false;
        }
    }

    static void releaseOwnedBy(LuaScript owner) {
        Iterator<Map.Entry<String, Mod>> it = MODS.entrySet().iterator();
        java.util.List<String> keys = new java.util.ArrayList<>();
        while (it.hasNext()) {
            Map.Entry<String, Mod> e = it.next();
            if (owner == null || e.getValue().owner == owner) keys.add(e.getKey());
        }
        keys.forEach(PlayerMods::clear);
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) {
            MODS.clear();
            ORIGINAL.clear();
            return;
        }
        Movement.tick(mc);
        if (on("fly")) p.getAbilities().mayfly = true;
        // noFall is a packet change: see PacketHooks.modifyOutgoing.
        if (on("fastPlace")) ((dev.luancher.mod.mixin.MinecraftAccessor) mc).luancher$setRightClickDelay(0);
        if (on("autoSprint") && p.input.hasForwardImpulse() && !p.isShiftKeyDown() && p.getFoodData().getFoodLevel() > 6) {
            p.setSprinting(true);
        }
    }

    static Map<String, Object> describe() {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        MODS.forEach((k, v) -> out.put(k, v.value));
        return out;
    }
}
