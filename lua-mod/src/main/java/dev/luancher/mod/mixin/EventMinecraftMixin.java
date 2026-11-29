package dev.luancher.mod.mixin;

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
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || !Events.active()) return;
        if (Events.fire("click", true, () -> acc().luancher$startAttack(), Events.target(mc.hitResult, "button", "Left"))) {
            Events.leftHeldCancelled = true;   // holding the button after a cancelled click does not mine or hit either
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void luancher$holdLeft(boolean down, CallbackInfo ci) {
        if (!down) Events.leftHeldCancelled = false;
        else if (Events.leftHeldCancelled) ci.cancel();
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void luancher$right(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || !Events.active()) return;
        if (Events.fire("click", true, () -> acc().luancher$startUseItem(), Events.target(mc.hitResult, "button", "Right"))) ci.cancel();
    }

    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void luancher$middle(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.player == null || !Events.active()) return;
        if (Events.fire("click", true, () -> acc().luancher$pickBlockOrEntity(), Events.target(mc.hitResult, "button", "Middle"))) ci.cancel();
    }
}
