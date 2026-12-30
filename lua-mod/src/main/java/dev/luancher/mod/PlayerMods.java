package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Client-side player modifications from PlayerService. Keep one-shot changes until Clear without retaining
 * their Lua state. Failed or cancelled executions release only their own current settings.
 * Attribute changes only affect the client's own movement prediction.
 */
public final class PlayerMods {
    private PlayerMods() {}

    private record Mod(int execution, double value) {}

    private static final Map<String, Mod> MODS = new HashMap<>();
    // The vanilla abilities packet can replace a local value with the very same value.
    // VelocityMixin increments this on the client thread only after vanilla applied it.
    public static long abilityUpdates;
    private record Flight(long revision, boolean allowed, boolean flying, boolean creative, boolean spectator) {}
    private record FlightSpeed(long revision, float previous, float applied) {}
    private static Flight flight;
    private static FlightSpeed flightSpeed;
    private static LocalPlayer bound;
    private static net.minecraft.client.multiplayer.ClientLevel world;

    // Loading the mod in the menu must not bootstrap the attribute registry.
    private static final class PlayerAttributes {
        static final Identifier LOCAL = Identifier.fromNamespaceAndPath("luancher", "movement");
        static final Map<String, Holder<Attribute>> ATTRIBUTES = Map.of(
            "speed", Attributes.MOVEMENT_SPEED,
            "step", Attributes.STEP_HEIGHT,
            "jump", Attributes.JUMP_STRENGTH,
            "gravity", Attributes.GRAVITY,
            "blockReach", Attributes.BLOCK_INTERACTION_RANGE,
            "entityReach", Attributes.ENTITY_INTERACTION_RANGE,
            "safeFall", Attributes.SAFE_FALL_DISTANCE
        );
    }

    static void bind(LocalPlayer p) {
        var level = Minecraft.getInstance().level;
        if (bound != null && (bound != p || world != level)) {
            // A respawn is not a disconnect. Only unwind settings bound to the
            // old player, leaving unrelated switches owned by running scripts.
            Movement.releaseOwnedBy(null);
            clear("fly");
            clear("flySpeed");
            PlayerAttributes.ATTRIBUTES.keySet().forEach(PlayerMods::clear);
        }
        bound = p;
        world = level;
    }

    static void detach() {
        Movement.releaseOwnedBy(null);
        releaseOwnedBy(null);
        bound = null;
        world = null;
    }

    static void set(LuaScript owner, String key, double value) {
        LocalPlayer p = LuaApi.player();
        if (key.equals("slippy")) {
            float f = (float) value;
            // LivingEntity divides acceleration by friction cubed.
            // Even a positive f can round to zero in computeModifiedFriction.
            if (!(1f - (1f - f) > 0) || !Float.isFinite(f))
                throw new IllegalArgumentException("Slipperiness must be positive with a finite acceleration");
        }
        bind(p);
        var attribute = PlayerAttributes.ATTRIBUTES.get(key);
        if (attribute != null) {
            AttributeInstance a = p.getAttribute(attribute);
            if (a == null) throw new IllegalStateException("The player has no attribute " + key);
            // Vanilla replaces all modifiers on a server update. Removing only ours on Clear
            // leaves both a new base and any equipment or server modifiers intact.
            double base = a.getBaseValue();
            double desired = key.equals("speed") ? base * value : value;
            a.addOrUpdateTransientModifier(new AttributeModifier(PlayerAttributes.LOCAL, desired - base,
                AttributeModifier.Operation.ADD_VALUE));
        } else if (key.equals("fly")) {
            var abilities = p.getAbilities();
            if (flight == null || flight.revision != abilityUpdates || !abilities.mayfly
                    || flight.creative != p.isCreative() || flight.spectator != p.isSpectator())
                flight = new Flight(abilityUpdates, abilities.mayfly, abilities.flying, p.isCreative(), p.isSpectator());
            if (value != 0) {
                abilities.mayfly = true;
                abilities.flying = true;
            } else if (!p.isCreative() && !p.isSpectator()) {
                abilities.mayfly = false;
                abilities.flying = false;
            }
        } else if (key.equals("flySpeed")) {
            var abilities = p.getAbilities();
            float speed = abilities.getFlyingSpeed();
            float previous = flightSpeed != null && flightSpeed.revision == abilityUpdates && speed == flightSpeed.applied
                ? flightSpeed.previous : speed;
            flightSpeed = new FlightSpeed(abilityUpdates, previous, (float) (.05 * value));
            abilities.setFlyingSpeed(flightSpeed.applied);
        }
        MODS.put(key, new Mod(owner.execution, value));
    }

    /** Vanilla interaction range before a local SetReach, including creative and server modifiers. */
    static double serverRange(LocalPlayer p, Holder<Attribute> key) {
        AttributeInstance a = p.getAttribute(key);
        if (a == null || !a.hasModifier(PlayerAttributes.LOCAL)) return p.getAttributeValue(key);
        var original = new AttributeInstance(key, ignored -> {});
        original.replaceFrom(a);
        original.removeModifier(PlayerAttributes.LOCAL);
        return original.getValue();
    }

    // KEEP_ATTRIBUTES respawns copy transient modifiers by reference before
    // the next tick. A subsequent server update creates new instances.
    static void removeLocal(LocalPlayer p, Holder<Attribute> key, AttributeModifier local) {
        if (local == null) return;
        var attribute = p.getAttribute(key);
        if (attribute != null && attribute.getModifier(local.id()) == local) attribute.removeModifier(local.id());
        LocalPlayer current = Minecraft.getInstance().player;
        if (current != null && current != p) {
            var copy = current.getAttribute(key);
            if (copy != null && copy.getModifier(local.id()) == local) copy.removeModifier(local.id());
        }
    }

    static void clearOwned(String key, int execution) {
        Mod m = MODS.get(key);
        if (m != null && m.execution == execution) clear(key);
    }

    static void clear(String key) {
        Mod m = MODS.remove(key);
        if (m == null) return;
        LocalPlayer p = bound;
        var attribute = PlayerAttributes.ATTRIBUTES.get(key);
        if (p != null && attribute != null) {
            AttributeInstance a = p.getAttribute(attribute);
            if (a != null) removeLocal(p, attribute, a.getModifier(PlayerAttributes.LOCAL));
        } else if (key.equals("fly")) {
            Flight old = flight;
            flight = null;
            if (p == null || old == null || old.revision != abilityUpdates || p.isSpectator() != old.spectator) return;
            var abilities = p.getAbilities();
            if (p.isCreative() != old.creative) {
                // GameType.CREATIVE grants mayfly but leaves flying untouched.
                if (p.isCreative()) abilities.flying = old.flying;
            } else if (abilities.mayfly == (m.value != 0)) {
                abilities.mayfly = old.allowed;
                abilities.flying = old.flying;
            }
        } else if (key.equals("flySpeed")) {
            FlightSpeed old = flightSpeed;
            flightSpeed = null;
            if (p != null && old != null && old.revision == abilityUpdates && p.getAbilities().getFlyingSpeed() == old.applied)
                p.getAbilities().setFlyingSpeed(old.previous);
        }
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

    static void releaseOwnedBy(LuaScript owner) {
        Iterator<Map.Entry<String, Mod>> it = MODS.entrySet().iterator();
        java.util.List<String> keys = new java.util.ArrayList<>();
        while (it.hasNext()) {
            Map.Entry<String, Mod> e = it.next();
            if (owner == null || e.getValue().execution == owner.execution) keys.add(e.getKey());
        }
        keys.forEach(PlayerMods::clear);
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (bound == null) return;
        if (p == null) { detach(); return; }
        if (bound != p || world != mc.level) bind(p);
        if (MODS.isEmpty() && Movement.speedMode.isEmpty() && Movement.flyMode.isEmpty()) {
            bound = null;
            world = null;
            return;
        }
        Movement.tick(mc);
        var abilities = p.getAbilities();
        if (on("fly") && !abilities.mayfly) {
            // A server update must not leave fly switched on but dead. Turning it off returns to the new state.
            flight = new Flight(abilityUpdates, false, abilities.flying, p.isCreative(), p.isSpectator());
            abilities.mayfly = true;
        }
        // noFall is a packet change: see PacketHooks.modifyOutgoing.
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
