package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** EventService.OnClick: left, right and middle clicks in the world (before attack / break / use). */
@Mixin(Minecraft.class)
public abstract class EventMinecraftMixin {
    private static MinecraftAccessor acc() { return (MinecraftAccessor) Minecraft.getInstance(); }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void luancher$left(CallbackInfoReturnable<Boolean> cir) {
        if (ClientFeature.CLICK.disabled()) return;
        try {
            Minecraft mc = (Minecraft) (Object) this;
            if (mc.player == null || !Events.active()) return;
            if (Events.fire("click", true, () -> acc().luancher$startAttack(), Events.target(mc.hitResult, "button", "Left"))) {
                Events.leftHeldCancelled = true;   // holding the button after a cancelled click does not mine or hit either
                cir.setReturnValue(false);
            }
        } catch (Throwable failure) { ClientFeature.CLICK.fail(failure); }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void luancher$holdLeft(boolean down, CallbackInfo ci) {
        if (ClientFeature.CLICK.disabled()) return;
        try {
            if (!down) Events.leftHeldCancelled = false;
            else if (Events.leftHeldCancelled) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CLICK.fail(failure); }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void luancher$right(CallbackInfo ci) {
        if (ClientFeature.CLICK.disabled()) return;
        try {
            Minecraft mc = (Minecraft) (Object) this;
            if (mc.player == null || !Events.active()) return;
            if (Events.fire("click", true, () -> acc().luancher$startUseItem(), Events.target(mc.hitResult, "button", "Right"))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CLICK.fail(failure); }
    }

    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void luancher$middle(CallbackInfo ci) {
        if (ClientFeature.CLICK.disabled()) return;
        try {
            Minecraft mc = (Minecraft) (Object) this;
            if (mc.player == null || !Events.active()) return;
            if (Events.fire("click", true, () -> acc().luancher$pickBlockOrEntity(), Events.target(mc.hitResult, "button", "Middle"))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CLICK.fail(failure); }
    }
}
