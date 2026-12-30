package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** PlayerService.SetNoSlow: soul sand, honey, cobwebs, berry bushes and powder snow do not slow the player down. */
@Mixin(Entity.class)
public abstract class EntitySlowMixin {
    @ModifyReturnValue(method = "getBlockSpeedFactor", at = @At("RETURN"))
    private float luancher$noSlowBlocks(float factor) {
        if (ClientFeature.SLOWDOWN.disabled()) return factor;
        try {
            if (!ClientFeature.onClientThread()) return factor;
            return (Object) this == Minecraft.getInstance().player && PlayerMods.isOn("noSlow") ? Math.max(1f, factor) : factor;
        } catch (Throwable failure) { ClientFeature.SLOWDOWN.fail(failure); return factor; }
    }

    @Inject(method = "makeStuckInBlock", at = @At("HEAD"), cancellable = true)
    private void luancher$noWeb(BlockState state, Vec3 speed, CallbackInfo ci) {
        if (ClientFeature.SLOWDOWN.disabled()) return;
        try {
            if (!ClientFeature.onClientThread()) return;
            if ((Object) this == Minecraft.getInstance().player && PlayerMods.isOn("noSlow")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.SLOWDOWN.fail(failure); }
    }
}
