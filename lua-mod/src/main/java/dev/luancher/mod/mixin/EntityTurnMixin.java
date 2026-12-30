package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.CameraHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityTurnMixin {
    /** The mouse turns the free camera instead of the player while freecam or freelook is on. */
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void luancher$turn(double dx, double dy, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (!ClientFeature.onClientThread()) return;
            if ((Object) this == Minecraft.getInstance().player && (CameraHooks.freecam() || CameraHooks.freelook())) {
                CameraHooks.turn(dx, dy);
                ci.cancel();
            }
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }
}
