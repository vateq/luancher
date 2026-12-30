package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** EventService.OnJump (your own player only). */
@Mixin(LivingEntity.class)
public abstract class EventJumpMixin {
    @Inject(method = "jumpFromGround", at = @At("HEAD"), cancellable = true)
    private void luancher$jump(CallbackInfo ci) {
        if (ClientFeature.JUMP.disabled()) return;
        try {
            if (!ClientFeature.onClientThread()) return;
            LivingEntity self = (LivingEntity) (Object) this;
            if (self != Minecraft.getInstance().player || !Events.active()) return;
            if (Events.fire("jump", true, self::jumpFromGround, Events.data("px", self.getX(), "py", self.getY(), "pz", self.getZ()))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.JUMP.fail(failure); }
    }
}
