package dev.luancher.mod.mixin;

import dev.luancher.mod.Items;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While ItemService.InteractStart holds an item in use, the game does not stop because the use key is up. */
@Mixin(MultiPlayerGameMode.class)
public abstract class GameModeReleaseMixin {
    @Inject(method = "releaseUsingItem", at = @At("HEAD"), cancellable = true)
    private void luancher$keepUsing(Player player, CallbackInfo ci) {
        if (Items.holding()) ci.cancel();
    }
}
