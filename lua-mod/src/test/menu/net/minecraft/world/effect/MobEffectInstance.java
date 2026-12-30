package net.minecraft.world.effect;

import net.minecraft.core.Holder;

/** Visible effect data only. Local changes merge into the live instance, server updates replace it. */
public class MobEffectInstance {
    private final Holder<MobEffect> effect;
    private int duration, amplifier;
    private boolean ambient, visible, icon;

    public MobEffectInstance(Holder<MobEffect> effect, int duration, int amplifier, boolean ambient, boolean visible, boolean icon) {
        this.effect = effect;
        this.duration = duration;
        this.amplifier = Math.clamp(amplifier, 0, 255);
        this.ambient = ambient;
        this.visible = visible;
        this.icon = icon;
    }

    public Holder<MobEffect> getEffect() { return effect; }
    public int getDuration() { return duration; }
    public int getAmplifier() { return amplifier; }
    public boolean isAmbient() { return ambient; }
    public boolean isVisible() { return visible; }
    public boolean showIcon() { return icon; }

    public boolean update(MobEffectInstance next) {
        boolean stronger = next.amplifier > amplifier;
        boolean longer = duration != -1 && (next.duration == -1 || duration < next.duration);
        boolean replace = stronger || next.amplifier == amplifier && longer;
        boolean changed = replace || ambient && !next.ambient || visible != next.visible || icon != next.icon;
        if (replace) {
            duration = next.duration;
            amplifier = next.amplifier;
        }
        if (replace || !next.ambient) ambient = next.ambient;
        visible = next.visible;
        icon = next.icon;
        return changed;
    }
}
