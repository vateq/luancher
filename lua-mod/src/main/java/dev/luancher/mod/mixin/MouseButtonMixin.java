package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.MouseButtons;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which mouse buttons are down (Minecraft itself only tracks left, middle and right). */
@Mixin(MouseHandler.class)
public abstract class MouseButtonMixin {
    @Inject(method = "onButton", at = @At("HEAD"))
    private void luancher$button(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
        if (ClientFeature.MOUSE.disabled()) return;
        try {
            MouseButtons.set(info.button(), action != 0);
        } catch (Throwable failure) { ClientFeature.MOUSE.fail(failure); }
    }
}
