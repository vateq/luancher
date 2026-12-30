package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** PlayerService.SetNoSlow: eating, drinking, blocking and bows do not slow the player down. */
@Mixin(LocalPlayer.class)
public abstract class NoSlowMixin {
    // In 26.3 the sprint check and the input multiplier are independent.
    @ModifyReturnValue(method = "itemUseSpeedMultiplier", at = @At("RETURN"))
    private float luancher$itemSpeed(float factor) {
        if (ClientFeature.SLOWDOWN.disabled()) return factor;
        try {
            return PlayerMods.isOn("noSlow") ? Math.max(1f, factor) : factor;
        } catch (Throwable failure) { ClientFeature.SLOWDOWN.fail(failure); return factor; }
    }

    @ModifyReturnValue(method = "isSlowDueToUsingItem", at = @At("RETURN"))
    private boolean luancher$noSlowItems(boolean slow) {
        if (ClientFeature.SLOWDOWN.disabled()) return slow;
        try {
            return slow && !PlayerMods.isOn("noSlow");
        } catch (Throwable failure) { ClientFeature.SLOWDOWN.fail(failure); return slow; }
    }
}
