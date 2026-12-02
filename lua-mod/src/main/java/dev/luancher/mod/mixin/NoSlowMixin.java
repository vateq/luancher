package dev.luancher.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** PlayerService.SetNoSlow: eating, drinking, blocking and bows do not slow the player down. */
@Mixin(LocalPlayer.class)
public abstract class NoSlowMixin {
    @ModifyReturnValue(method = "isSlowDueToUsingItem", at = @At("RETURN"))
    private boolean luancher$noSlowItems(boolean slow) {
        return slow && !PlayerMods.isOn("noSlow");
    }
}
