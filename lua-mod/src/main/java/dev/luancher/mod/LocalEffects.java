package dev.luancher.mod;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.particles.*;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundSource;
import party.iroiro.luajava.Lua;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.luancher.mod.LuaApi.*;

/** Client-only, bounded effects. Every handle and listener belongs to one script execution. */
final class LocalEffects {
    private LocalEffects() {}

    record Effect(LuaScript owner, SoundInstance sound, Particle particle, boolean hasHandle) {
        Effect(LuaScript owner, SoundInstance sound, Particle particle) { this(owner, sound, particle, true); }
        boolean alive() {
            return sound != null ? mc().getSoundManager().isActive(sound) : particle.isAlive();
        }

        void stop() {
            if (sound != null) mc().getSoundManager().stop(sound);
            else particle.remove();
        }
    }

    /** Vanilla updates coordinates and stops the sound on removal. Never look up a recycled entity ID. */
    static final class FollowingSound extends EntityBoundSoundInstance {
        final Entity target;

        FollowingSound(SoundEvent event, Entity entity, float volume, float pitch, boolean loop) {
            super(event, SoundSource.AMBIENT, volume, pitch, entity, java.util.concurrent.ThreadLocalRandom.current().nextLong());
            target = entity;
            looping = loop;
        }
    }

    private static final Map<Integer, Effect> EFFECTS = new HashMap<>();
    private static final Set<LuaScript> LISTENERS = new HashSet<>();
    private static int sequence;

    private static final SoundEventListener LISTENER = (sound, events, distance) -> {
        if (ClientFeature.SOUND_EVENTS.disabled()) return;
        try {
            if (!ClientFeature.onClientThread() || LISTENERS.isEmpty()) return;
            var data = Map.of("Id", sound.getIdentifier().toString(), "Category", sound.getSource().name(),
                "Volume", sound.getVolume(), "Pitch", sound.getPitch(), "Relative", sound.isRelative(),
                "Loop", sound.isLooping(), "X", sound.getX(), "Y", sound.getY(), "Z", sound.getZ(),
                "Distance", distance);
            for (var owner : LISTENERS) owner.queue("localsound", data);
        } catch (Throwable failure) { ClientFeature.SOUND_EVENTS.fail(failure); }
    };

    static void register(Map<String, LuaApi.Native> n) {
        // soundListen(enabled) toggles local sound notifications for this script.
        n.put("soundListen", (sc, l) -> {
            if (!l.isBoolean(1)) throw new IllegalArgumentException("Expected a boolean");
            if (l.toBoolean(1)) {
                if (LISTENERS.isEmpty()) mc().getSoundManager().addListener(LISTENER);
                LISTENERS.add(sc);
            } else unsubscribe(sc);
            return NONE;
        });
        // playSoundAt(id,x,y,z,volume?,pitch?,loop?) returns a local handle or nil and a reason.
        n.put("playSoundAt", (sc, l) -> {
            if (mc().level == null) return of(null, "no_world");
            var id = RegistryData.identifier(str(l, 1));
            if (BuiltInRegistries.SOUND_EVENT.get(id).isEmpty()) return of(null, "unknown_sound");
            float volume = l.isNoneOrNil(5) ? 1 : (float) number(l, 5, 0, 4);
            float pitch = l.isNoneOrNil(6) ? 1 : (float) number(l, 6, 0.5, 2);
            if (!l.isNoneOrNil(7) && !l.isBoolean(7)) throw new IllegalArgumentException("Expected a loop flag");
            checkLimit(sc, true);
            var sound = new SimpleSoundInstance(id, SoundSource.AMBIENT, volume, pitch,
                SoundInstance.createUnseededRandom(), l.toBoolean(7), 0, SoundInstance.Attenuation.LINEAR,
                position(l, 2), position(l, 3), position(l, 4), false);
            if (mc().getSoundManager().play(sound) == SoundEngine.PlayResult.NOT_STARTED)
                return of(null, "not_started");
            return of(add(new Effect(sc, sound, null)));
        });
        // playSoundOn(id,entityId,volume?,pitch?,loop?) follows an entity. Returns a handle or nil and a reason.
        n.put("playSoundOn", (sc, l) -> {
            if (mc().level == null) return of(null, "no_world");
            var event = BuiltInRegistries.SOUND_EVENT.getOptional(RegistryData.identifier(str(l, 1))).orElse(null);
            if (event == null) return of(null, "unknown_sound");
            int id = integer(l, 2, Integer.MIN_VALUE, Integer.MAX_VALUE);
            var entity = mc().level.getEntity(id);
            if (entity == null || entity.isRemoved()) return of(null, "no_entity");
            float volume = l.isNoneOrNil(3) ? 1 : (float) number(l, 3, 0, 4);
            float pitch = l.isNoneOrNil(4) ? 1 : (float) number(l, 4, 0.5, 2);
            if (!l.isNoneOrNil(5) && !l.isBoolean(5)) throw new IllegalArgumentException("Expected a loop flag");
            checkLimit(sc, true);
            var sound = new FollowingSound(event, entity, volume, pitch, l.toBoolean(5));
            if (mc().getSoundManager().play(sound) == SoundEngine.PlayResult.NOT_STARTED)
                return of(null, "not_started");
            return of(add(new Effect(sc, sound, null)));
        });
        // simpleParticle(id,x,y,z,dx?,dy?,dz?,rgb?,scale?,block?,targetRgb?) returns a handle or nil and a reason.
        n.put("simpleParticle", (sc, l) -> {
            if (mc().level == null) return of(null, "no_world");
            var type = BuiltInRegistries.PARTICLE_TYPE.getOptional(RegistryData.identifier(str(l, 1))).orElse(null);
            if (type == null) return of(null, "unknown_particle");
            int rgb = l.isNoneOrNil(8) ? -1 : integer(l, 8, 0, 0xFFFFFF);
            float scale = l.isNoneOrNil(9) ? 1 : (float) number(l, 9, 0.01, 4);
            int end = l.isNoneOrNil(11) ? -1 : integer(l, 11, 0, 0xFFFFFF);
            BlockState block = null;
            if (!l.isNoneOrNil(10)) {
                var value = BuiltInRegistries.BLOCK.getOptional(RegistryData.identifier(str(l, 10))).orElse(null);
                if (value == null) return of(null, "unknown_block");
                block = value.defaultBlockState();
            }
            if (end != -1 && type != ParticleTypes.DUST_COLOR_TRANSITION) return of(null, "unexpected_target_color");
            var options = options(type, rgb, end, scale, block);
            if (options == null) return of(null, "requires_parameters");
            checkLimit(sc, false);
            var particle = mc().particleEngine.createParticle(options, position(l, 2), position(l, 3), position(l, 4),
                velocity(l, 5), velocity(l, 6), velocity(l, 7));
            if (particle == null) return of(null, "not_created");
            if (!(options instanceof DustParticleOptions || options instanceof DustColorTransitionOptions)) {
                if (!apply(particle, options instanceof ColorParticleOption ? -1 : rgb, scale))
                    return of(null, "unsupported_color");
            }
            return of(add(new Effect(sc, null, particle)));
        });
        // effectRemove(handle) stops an owned sound or removes an owned particle. Returns false if already gone.
        n.put("effectRemove", (sc, l) -> {
            int id = (int) number(l, 1, 1, Integer.MAX_VALUE);
            if (id != l.toNumber(1)) throw new IllegalArgumentException("Expected an integer effect handle");
            var e = EFFECTS.get(id);
            if (e == null || e.owner != sc) return of(false);
            EFFECTS.remove(id);
            e.stop();
            ended(id, e, "removed");
            return of(true);
        });
    }

    static ParticleOptions options(ParticleType<?> type, int rgb, int end, float scale, BlockState block) {
        if (block != null) {
            if (type == ParticleTypes.BLOCK) return new BlockParticleOption(ParticleTypes.BLOCK, block);
            if (type == ParticleTypes.BLOCK_MARKER) return new BlockParticleOption(ParticleTypes.BLOCK_MARKER, block);
            if (type == ParticleTypes.BLOCK_CRUMBLE) return new BlockParticleOption(ParticleTypes.BLOCK_CRUMBLE, block);
            if (type == ParticleTypes.DUST_PILLAR) return new BlockParticleOption(ParticleTypes.DUST_PILLAR, block);
            if (type == ParticleTypes.FALLING_DUST) return new BlockParticleOption(ParticleTypes.FALLING_DUST, block);
            throw new IllegalArgumentException("This particle does not accept a block");
        }
        if (type instanceof SimpleParticleType simple) return simple;
        if (rgb < 0) return null;
        if (type == ParticleTypes.DUST) return new DustParticleOptions(rgb, scale);
        if (type == ParticleTypes.DUST_COLOR_TRANSITION && end >= 0) return new DustColorTransitionOptions(rgb, end, scale);
        int color = rgb | 0xFF000000;
        if (type == ParticleTypes.ENTITY_EFFECT) return ColorParticleOption.create(ParticleTypes.ENTITY_EFFECT, color);
        if (type == ParticleTypes.TINTED_LEAVES) return ColorParticleOption.create(ParticleTypes.TINTED_LEAVES, color);
        if (type == ParticleTypes.FLASH) return ColorParticleOption.create(ParticleTypes.FLASH, color);
        return null;
    }

    static boolean apply(Particle particle, int rgb, float scale) {
        if (rgb != -1) {
            if (!(particle instanceof SingleQuadParticle quad)) {
                particle.remove();
                return false;
            }
            quad.setColor((rgb >> 16) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f);
        }
        if (scale != 1) particle.scale(scale);
        return true;
    }

    private static int integer(Lua l, int i, int min, int max) {
        double value = number(l, i, min, max);
        if ((int) value != value) throw new IllegalArgumentException("Expected an integer for argument #" + i);
        return (int) value;
    }

    // Legacy playSound does not expose a handle. It still participates in rollback and Clear.
    static void playUi(LuaScript sc, SoundInstance sound) {
        checkLimit(sc, true);
        if (mc().getSoundManager().play(sound) != SoundEngine.PlayResult.NOT_STARTED)
            add(new Effect(sc, sound, null, false));
    }

    static int add(Effect e) {
        do { if (++sequence <= 0) sequence = 1; } while (EFFECTS.containsKey(sequence));
        EFFECTS.put(sequence, e);
        return sequence;
    }

    private static void checkLimit(LuaScript owner, boolean sounds) {
        int count = 0, limit = sounds ? 32 : 512;
        if (EFFECTS.size() >= 2048) throw new IllegalArgumentException("Too many active local effects");
        for (var e : EFFECTS.values()) {
            if (e.owner == owner && (e.sound != null) == sounds && ++count >= limit)
                throw new IllegalArgumentException("Active " + (sounds ? "sound" : "particle") + " limit of " + limit + " reached");
        }
    }

    private static double position(Lua l, int i) { return number(l, i, -30000000, 30000000); }
    private static double velocity(Lua l, int i) { return l.isNoneOrNil(i) ? 0 : number(l, i, -16, 16); }

    private static double number(Lua l, int i, double min, double max) {
        return bounded(l.isNumber(i) ? l.toNumber(i) : Double.NaN, i, min, max);
    }

    static double bounded(double value, int i, double min, double max) {
        if (!(value >= min && value <= max))
            throw new IllegalArgumentException("Argument #" + i + " must be between " + min + " and " + max);
        return value;
    }

    private static void ended(int handle, Effect effect, String reason) {
        if (effect.hasHandle && effect.owner != null && effect.sound != null)
            effect.owner.queue("localsoundend", handle, reason);
    }

    static void tick() {
        if (EFFECTS.isEmpty()) return;
        EFFECTS.entrySet().removeIf(entry -> {
            var e = entry.getValue();
            boolean lost = e.sound instanceof FollowingSound bound && bound.target.isRemoved();
            if (!lost && e.alive()) return false;
            if (lost) e.stop();
            ended(entry.getKey(), e, lost ? "entity_removed" : "finished");
            return true;
        });
    }

    static void finish(LuaScript owner) {
        unsubscribe(owner);
        if (!EFFECTS.isEmpty()) EFFECTS.replaceAll((id, e) -> e.owner == owner ? new Effect(null, e.sound, e.particle, e.hasHandle) : e);
    }

    static boolean owns(LuaScript sc) {
        if (!EFFECTS.isEmpty()) for (var e : EFFECTS.values()) if (e.owner == sc) return true;
        return false;
    }

    private static void unsubscribe(LuaScript sc) {
        if (LISTENERS.remove(sc) && LISTENERS.isEmpty()) mc().getSoundManager().removeListener(LISTENER);
    }

    static void release(LuaScript sc) {
        if (sc != null) unsubscribe(sc);
        if (EFFECTS.isEmpty()) return;
        var it = EFFECTS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var e = entry.getValue();
            if (sc != null && sc != e.owner) continue;
            it.remove();
            ended(entry.getKey(), e, "world_changed");
            try { e.stop(); }
            catch (RuntimeException ex) { LuaLog.warn(e.owner == null ? "Luancher" : e.owner.name,
                "Could not remove local effect: " + ex.getMessage()); }
        }
    }
}
