package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** EventService.OnInventoryClose and OnRespawn. */
@Mixin(LocalPlayer.class)
public abstract class EventPlayerMixin {
    @Inject(method = "closeContainer", at = @At("HEAD"), cancellable = true)
    private void luancher$close(CallbackInfo ci) {
        if (ClientFeature.CLOSE.disabled()) return;
        try {
            if (Events.onCloseContainer()) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CLOSE.fail(failure); }
    }

    // A later HEAD cancellation can skip RETURN. Scope the marker to the actual local close.
    @WrapOperation(method = "closeContainer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/player/LocalPlayer;clientSideCloseContainer()V"))
    private void luancher$closed(LocalPlayer player, Operation<Void> original) {
        boolean previous = Events.inClose;
        Events.inClose = true;
        try { original.call(player); }
        finally { Events.inClose = previous; }
    }

    @Inject(method = "clientSideCloseContainer", at = @At("HEAD"), cancellable = true)
    private void luancher$serverClose(CallbackInfo ci) {
        if (ClientFeature.CLOSE.disabled()) return;
        try {
            if (Events.onServerClose()) ci.cancel();
        } catch (Throwable failure) { ClientFeature.CLOSE.fail(failure); }
    }

    @Inject(method = "respawn", at = @At("HEAD"), cancellable = true)
    private void luancher$respawn(CallbackInfo ci) {
        if (ClientFeature.RESPAWN.disabled()) return;
        try {
            if (!Events.active()) return;
            LocalPlayer self = (LocalPlayer) (Object) this;
            if (Events.fire("respawn", true, self::respawn, Events.data())) ci.cancel();
        } catch (Throwable failure) { ClientFeature.RESPAWN.fail(failure); }
    }
}
