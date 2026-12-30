package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.ClientViewApi;
import dev.luancher.mod.LuancherApi;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Client window title, completed frames and successful resource loads. */
@Mixin(Minecraft.class)
public abstract class TitleMixin {
    @Inject(method = "createTitle", at = @At("HEAD"), cancellable = true)
    private void luancher$title(CallbackInfoReturnable<String> cir) {
        if (ClientFeature.TITLE.disabled()) return;
        try {
            String t = LuancherApi.customTitle;
            if (t != null) cir.setReturnValue(t);
        } catch (Throwable failure) { ClientFeature.TITLE.fail(failure); }
    }

    // Use the interval the client already measured after the FPS limiter. No clock or CallbackInfo on this path.
    @ModifyArg(method = "renderFrame(Z)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;logFrameDuration(J)V"), index = 0)
    private long luancher$frame(long nanos) {
        if (ClientFeature.FRAME.disabled()) return nanos;
        try {
            ClientViewApi.rendered(nanos);
            return nanos;
        } catch (Throwable failure) { ClientFeature.FRAME.fail(failure); return nanos; }
    }

    @Inject(method = "onResourceLoadFinished(Lnet/minecraft/client/GameLoadCookie;)V", at = @At("TAIL"))
    private void luancher$resources(CallbackInfo ci) {
        if (ClientFeature.RELOAD.disabled()) return;
        try {
            ClientViewApi.resourcesReloaded();
        } catch (Throwable failure) { ClientFeature.RELOAD.fail(failure); }
    }
}
