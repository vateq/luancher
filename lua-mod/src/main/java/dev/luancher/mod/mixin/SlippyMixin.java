package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** PlayerService.SetSlippy(0.98): every block is as slippery as that (ice is 0.98, normal blocks 0.6). */
@Mixin(Block.class)
public abstract class SlippyMixin {
    @ModifyReturnValue(method = "getFriction", at = @At("RETURN"))
    private float luancher$slippy(float friction) {
        if (ClientFeature.FRICTION.disabled()) return friction;
        try {
            if (!ClientFeature.onClientThread()) return friction;
            return PlayerMods.isSet("slippy") ? (float) PlayerMods.value("slippy", friction) : friction;
        } catch (Throwable failure) { ClientFeature.FRICTION.fail(failure); return friction; }
    }
}
