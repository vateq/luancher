package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.luancher.mod.CameraHooks;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow private boolean detached;

    @Shadow protected abstract void setRotation(float yRot, float xRot);

    @Shadow protected abstract void setPosition(Vec3 pos);

    /** Script rotations (CameraService) move every frame, so they are smooth at any FPS. */
    @Inject(method = "alignWithEntity", at = @At("HEAD"))
    private void luancher$scriptRotation(float partial, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            CameraHooks.frame();
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }

    /** Freelook: the camera uses the free yaw/pitch (in third person it orbits the player). */
    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setRotation(FF)V"), require = 0)
    private void luancher$freelook(Camera self, float yRot, float xRot, Operation<Void> original) {
        if (!ClientFeature.CAMERA.disabled()) {
            try {
                if (CameraHooks.freelook()) {
                    float yaw = CameraHooks.yaw(), pitch = CameraHooks.pitch();
                    yRot = yaw;
                    xRot = pitch;
                }
            } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
        }
        original.call(self, yRot, xRot);
    }

    /** Freecam: after the normal setup, move the camera to the free position. */
    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void luancher$freecam(float partial, CallbackInfo ci) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (!CameraHooks.freecam()) return;
            detached = true;
            setRotation(CameraHooks.yaw(), CameraHooks.pitch());
            setPosition(CameraHooks.freecamPos(partial));
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }

    /** Third-person distance (CameraService.SetDistance). */
    @ModifyVariable(method = "getMaxZoom", at = @At("HEAD"), argsOnly = true)
    private float luancher$distance(float wanted) {
        if (ClientFeature.CAMERA.disabled()) return wanted;
        try {
            double d = CameraHooks.distance();
            return d > 0 ? (float) d : wanted;
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); return wanted; }
    }

    /** No wall collision for the third-person camera. */
    @Inject(method = "getMaxZoom", at = @At("HEAD"), cancellable = true)
    private void luancher$clip(float wanted, CallbackInfoReturnable<Float> cir) {
        if (ClientFeature.CAMERA.disabled()) return;
        try {
            if (CameraHooks.clip()) {
                double d = CameraHooks.distance();
                cir.setReturnValue(d > 0 ? (float) d : wanted);
            }
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); }
    }

    @ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
    private float luancher$zoom(float fov) {
        if (ClientFeature.CAMERA.disabled()) return fov;
        try {
            double z = CameraHooks.zoom();
            return z > 1.0001 || z < 0.9999 ? (float) (fov / z) : fov;
        } catch (Throwable failure) { ClientFeature.CAMERA.fail(failure); return fov; }
    }
}
