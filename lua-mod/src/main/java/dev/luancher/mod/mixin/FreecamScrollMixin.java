package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.CameraHooks;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Freecam: the mouse wheel changes the camera speed instead of the hotbar slot. */
@Mixin(MouseHandler.class)
public abstract class FreecamScrollMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void luancher$freecamScroll(long window, double dx, double dy, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (CameraHooks.scroll(dy)) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }
}
