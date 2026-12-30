package net.minecraft.client.player;

public class LocalPlayer extends AbstractClientPlayer {
    public int tickCount;
    private final java.util.Map<net.minecraft.core.Holder<?>, net.minecraft.world.effect.MobEffectInstance> effects = new java.util.HashMap<>();
    public net.minecraft.world.effect.MobEffectInstance getEffect(net.minecraft.core.Holder<?> type) { return effects.get(type); }
    public boolean addEffect(net.minecraft.world.effect.MobEffectInstance value) {
        var current = effects.putIfAbsent(value.getEffect(), value);
        return current == null || current.update(value);
    }
    public void forceAddEffect(net.minecraft.world.effect.MobEffectInstance value, net.minecraft.world.entity.Entity source) {
        effects.put(value.getEffect(), value);
    }
    public boolean removeEffect(net.minecraft.core.Holder<?> type) { return effects.remove(type) != null; }
    public void setYHeadRot(float yaw) {}
}
