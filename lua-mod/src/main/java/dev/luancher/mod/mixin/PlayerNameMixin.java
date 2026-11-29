package dev.luancher.mod.mixin;

import dev.luancher.mod.Ghost;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** GhostService.SetName: your own name, as only your client shows it. */
@Mixin(Player.class)
public abstract class PlayerNameMixin {
    @Inject(method = "getName", at = @At("HEAD"), cancellable = true)
    private void luancher$name(CallbackInfoReturnable<Component> cir) {
        Component c = Ghost.nameFor((Player) (Object) this);
        if (c != null) cir.setReturnValue(c);
    }

    @Inject(method = "getDisplayName", at = @At("HEAD"), cancellable = true)
    private void luancher$displayName(CallbackInfoReturnable<Component> cir) {
        Component c = Ghost.nameFor((Player) (Object) this);
        if (c != null) cir.setReturnValue(c);
    }
}
