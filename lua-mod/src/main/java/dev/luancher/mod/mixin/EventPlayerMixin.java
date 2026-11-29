package dev.luancher.mod.mixin;

import dev.luancher.mod.Events;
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
        if (Events.onCloseContainer()) { ci.cancel(); return; }
        Events.inClose = true;
    }

    @Inject(method = "closeContainer", at = @At("RETURN"))
    private void luancher$closed(CallbackInfo ci) { Events.inClose = false; }

    @Inject(method = "clientSideCloseContainer", at = @At("HEAD"), cancellable = true)
    private void luancher$serverClose(CallbackInfo ci) {
        if (Events.onServerClose()) ci.cancel();
    }

    @Inject(method = "respawn", at = @At("HEAD"), cancellable = true)
    private void luancher$respawn(CallbackInfo ci) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        if (Events.fire("respawn", true, self::respawn, Events.data())) ci.cancel();
    }
}
