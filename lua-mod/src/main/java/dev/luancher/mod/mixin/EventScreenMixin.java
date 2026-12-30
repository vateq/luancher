package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** EventService.OnInventoryOpen / OnScreenOpen. */
@Mixin(Gui.class)
public abstract class EventScreenMixin {
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void luancher$setScreen(Screen screen, CallbackInfo ci) {
        if (ClientFeature.SCREEN.disabled()) return;
        try {
            if (Events.onSetScreen(screen)) ci.cancel();
        } catch (Throwable failure) { ClientFeature.SCREEN.fail(failure); }
    }
}
