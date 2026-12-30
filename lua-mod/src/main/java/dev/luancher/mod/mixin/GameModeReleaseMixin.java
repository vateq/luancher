package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Ghost;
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
    // Server game events and respawns use different overloads, including writes of the current mode.
    @Inject(method = "setLocalMode(Lnet/minecraft/world/level/GameType;)V", at = @At("HEAD"))
    private void luancher$modeChanged(CallbackInfo ci) {
        if (ClientFeature.GAME_MODE.disabled()) return;
        try {
            Ghost.onModeWrite((MultiPlayerGameMode) (Object) this);
        } catch (Throwable failure) { ClientFeature.GAME_MODE.fail(failure); }
    }

    @Inject(method = "setLocalMode(Lnet/minecraft/world/level/GameType;Lnet/minecraft/world/level/GameType;)V", at = @At("HEAD"))
    private void luancher$modeReset(CallbackInfo ci) {
        if (ClientFeature.GAME_MODE.disabled()) return;
        try {
            Ghost.onModeWrite((MultiPlayerGameMode) (Object) this);
        } catch (Throwable failure) { ClientFeature.GAME_MODE.fail(failure); }
    }

    @Inject(method = "releaseUsingItem", at = @At("HEAD"), cancellable = true)
    private void luancher$keepUsing(Player player, CallbackInfo ci) {
        if (ClientFeature.ITEMS.disabled()) return;
        try {
            if (Items.holding()) ci.cancel();
        } catch (Throwable failure) { ClientFeature.ITEMS.fail(failure); }
    }
}
