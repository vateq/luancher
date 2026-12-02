package dev.luancher.mod.mixin;

import dev.luancher.mod.PlayerMods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** PlayerService.SetKnockback(h, v): knockback from the server (hits and explosions) on the player, scaled. */
@Mixin(ClientPacketListener.class)
public abstract class VelocityMixin {
    @Unique private Vec3 luancher$before;

    @Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
    private void luancher$motion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        var p = Minecraft.getInstance().player;
        if (p == null || packet.id() != p.getId() || !PlayerMods.isSet("knockbackH")) return;
        Vec3 v = p.getDeltaMovement();
        double h = PlayerMods.value("knockbackH", 1), y = PlayerMods.value("knockbackV", 1);
        p.setDeltaMovement(v.x * h, v.y * y, v.z * h);
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void luancher$explosionStart(ClientboundExplodePacket packet, CallbackInfo ci) {
        var p = Minecraft.getInstance().player;
        luancher$before = p == null ? null : p.getDeltaMovement();
    }

    @Inject(method = "handleExplosion", at = @At("TAIL"))
    private void luancher$explosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        var p = Minecraft.getInstance().player;
        if (p == null || luancher$before == null || !PlayerMods.isSet("knockbackH")) return;
        Vec3 d = p.getDeltaMovement().subtract(luancher$before);
        double h = PlayerMods.value("knockbackH", 1), y = PlayerMods.value("knockbackV", 1);
        p.setDeltaMovement(luancher$before.add(d.x * h, d.y * y, d.z * h));
    }
}
