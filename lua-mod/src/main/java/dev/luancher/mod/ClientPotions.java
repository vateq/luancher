package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/** Client effects expire even when temporarily covered by another script. Server replacements win. */
final class ClientPotions {
    private ClientPotions() {}

    private static WeakReference<LocalPlayer> subject = new WeakReference<>(null);
    private static final Map<Holder<MobEffect>, Changes> effects = new HashMap<>();
    private static final LocalLayers<Boolean> brightness = new LocalLayers<>();
    private static MobEffectInstance light;

    private record State(int duration, int tick, int level, boolean ambient, boolean visible, boolean icon) {
        static State read(LocalPlayer p, MobEffectInstance effect) {
            return effect == null ? null : new State(effect.getDuration(), p.tickCount, effect.getAmplifier(),
                effect.isAmbient(), effect.isVisible(), effect.showIcon());
        }

        int left(LocalPlayer p) { return duration < 0 ? duration : Math.max(0, duration - (p.tickCount - tick)); }

        boolean matches(LocalPlayer p, MobEffectInstance e) {
            return e.getAmplifier() == level && e.isAmbient() == ambient && e.isVisible() == visible
                && e.showIcon() == icon && Math.abs(e.getDuration() - left(p)) <= 1;
        }
    }

    private static final class Changes {
        final LocalLayers<State> values = new LocalLayers<>();
        final State original;
        MobEffectInstance shown;
        Changes(LocalPlayer p, MobEffectInstance current) { original = State.read(p, current); }

        boolean current(LocalPlayer p, MobEffectInstance e) {
            var value = values.get(null);
            if (e == null) return shown == null || (value != null && value.left(p) == 0);
            return e == shown && value != null && value.matches(p, e);
        }

        void restore(LocalPlayer p, Holder<MobEffect> type) {
            var prior = values.get(original);
            p.removeEffect(type);
            if (prior != null && prior.left(p) != 0)
                p.addEffect(new MobEffectInstance(type, prior.left(p), prior.level, prior.ambient, prior.visible, prior.icon));
            shown = p.getEffect(type);
        }
    }

    static void forget() {
        effects.clear();
        brightness.clear();
        subject.clear();
        light = null;
    }

    private static void player(LocalPlayer p) {
        if (!subject.refersTo(p)) {
            effects.clear();
            light = null;
            subject = new WeakReference<>(p);
        }
    }

    static void set(LuaScript sc, LocalPlayer p, Holder<MobEffect> type, MobEffectInstance value) {
        player(p);
        if (light != null && type.equals(MobEffects.NIGHT_VISION)) removeLight(p);
        var before = p.getEffect(type);
        var change = effects.get(type);
        if (change == null || !change.current(p, before)) change = new Changes(p, before);
        if (value == null) p.removeEffect(type);
        else p.addEffect(value);
        change.shown = p.getEffect(type);
        change.values.put(sc, State.read(p, change.shown));
        effects.put(type, change);
    }

    static void fullbright(LuaScript owner, boolean enabled) {
        brightness.put(owner, enabled);
        if (!enabled) removeLight(Minecraft.getInstance().player);
    }

    private static void removeLight(LocalPlayer p) {
        if (light != null && p != null && subject.refersTo(p) && p.getEffect(MobEffects.NIGHT_VISION) == light
                && light.getAmplifier() == 0 && !light.isAmbient() && !light.isVisible() && !light.showIcon())
            p.removeEffect(MobEffects.NIGHT_VISION);
        light = null;
    }

    static void tick(LocalPlayer p) {
        if (p == null || (!brightness.get(false) && effects.isEmpty())) return;
        player(p);
        if (!brightness.get(false)) return;
        var current = p.getEffect(MobEffects.NIGHT_VISION);
        if (current != null && (current != light || current.getDuration() >= 400)) return;
        if (current == light) removeLight(p);
        if (p.getEffect(MobEffects.NIGHT_VISION) != null) return;
        light = new MobEffectInstance(MobEffects.NIGHT_VISION, 1200, 0, false, false, false);
        p.addEffect(light);
    }

    static void end(LuaScript sc, boolean success) {
        var p = Minecraft.getInstance().player;
        if (brightness.end(sc, success) && !brightness.get(false)) removeLight(p);
        if (effects.isEmpty()) return;
        if (p == null || !subject.refersTo(p)) { effects.clear(); return; }
        effects.entrySet().removeIf(entry -> {
            var type = entry.getKey();
            var change = entry.getValue();
            if (light != null && type.equals(MobEffects.NIGHT_VISION)) removeLight(p);
            if (!change.current(p, p.getEffect(type))) return true;
            if (change.values.end(sc, success)) change.restore(p, type);
            return change.values.empty();
        });
    }
}
