package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.luancher.mod.CameraHooks;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererBobMixin {
    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void luancher$noHurtCam(CameraRenderState state, PoseStack pose, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (CameraHooks.noHurtCam()) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void luancher$noBob(CameraRenderState state, PoseStack pose, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (CameraHooks.noBob()) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }
}
