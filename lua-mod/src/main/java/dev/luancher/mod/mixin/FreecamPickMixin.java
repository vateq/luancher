package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.CameraHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Freecam: the crosshair targets blocks and entities from the free camera, not from the player's eyes. */
@Mixin(LocalPlayer.class)
public abstract class FreecamPickMixin {
    @Inject(method = "pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;", at = @At("HEAD"), cancellable = true)
    private static void luancher$freecamPick(Entity entity, double blockRange, double entityRange, float partial, CallbackInfoReturnable<HitResult> cir) {
        if (ClientFeature.CAMERA_PICK.disabled()) return;
        try {
            if (CameraHooks.freecam() && entity == Minecraft.getInstance().player) cir.setReturnValue(CameraHooks.freecamPick(blockRange, entityRange, partial));
        } catch (Throwable failure) { ClientFeature.CAMERA_PICK.fail(failure); }
    }
}
