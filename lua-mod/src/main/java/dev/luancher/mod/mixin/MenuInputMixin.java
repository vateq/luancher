package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Controls;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * UserInputService.SetMenuInput: with a window open Minecraft skips every key binding (walking still reads the keys,
 * but attack, mining, use, place, drop, hotbar keys, swap... do nothing). With menu input on, the key bindings are
 * handled the normal way each tick even then, so held and pressed keys of scripts act as with no window open.
 */
@Mixin(Minecraft.class)
public abstract class MenuInputMixin {
    /** UserInputService.SetMissDelay(false): a click that hit nothing does not block attacking for 10 ticks. */
    @Inject(method = "tick", at = @At("HEAD"))
    private void luancher$noMissDelay(CallbackInfo ci) {
        if (ClientFeature.MENU_KEYS.disabled()) return;
        try {
            Minecraft mc = (Minecraft) (Object) this;
            if (Controls.noMissDelay() && mc.gui.screen() == null) ((MinecraftAccessor) mc).luancher$setMissTime(0);
        } catch (Throwable failure) { ClientFeature.MENU_KEYS.fail(failure); }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void luancher$menuKeys(CallbackInfo ci) {
        if (ClientFeature.MENU_KEYS.disabled()) return;
        try {
            Minecraft mc = (Minecraft) (Object) this;
            if (!Controls.menuInput() || mc.player == null || mc.gameMode == null || mc.gui.screen() == null
                || mc.gui.overlay() != null || mc.isPaused()) return;
            MinecraftAccessor acc = (MinecraftAccessor) mc;
            Controls.inMenuKeys = true;
            try {
                acc.luancher$setMissTime(0);
                acc.luancher$handleKeybinds();
            } finally {
                Controls.inMenuKeys = false;
            }
        } catch (Throwable failure) { ClientFeature.MENU_KEYS.fail(failure); }
    }

    /** The last step of the key bindings: holding attack keeps mining / hitting (normally only with the mouse grabbed). */
    @ModifyArg(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;continueAttack(Z)V"))
    private boolean luancher$menuAttack(boolean down) {
        if (ClientFeature.MENU_KEYS.disabled()) return down;
        try {
            if (!Controls.inMenuKeys) return down;
            return ((Minecraft) (Object) this).options.keyAttack.isDown();
        } catch (Throwable failure) { ClientFeature.MENU_KEYS.fail(failure); return down; }
    }
}
