package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Ghost;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** GhostService.SetName also changes your row in the Tab player list. */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {
    @Inject(method = "getNameForDisplay", at = @At("HEAD"), cancellable = true)
    private void luancher$name(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        if (ClientFeature.NAME.disabled()) return;
        try {
            Component c = Ghost.nameFor(info.getProfile().id());
            if (c != null) cir.setReturnValue(c);
        } catch (Throwable failure) { ClientFeature.NAME.fail(failure); }
    }
}
