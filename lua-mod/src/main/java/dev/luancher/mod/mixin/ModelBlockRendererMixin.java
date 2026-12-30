package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.XRay;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Faces that touch a see-through block are drawn, so you can look through it at what is behind. */
@Mixin(ModelBlockRenderer.class)
public abstract class ModelBlockRendererMixin {
    @Inject(method = "shouldRenderFace", at = @At("HEAD"), cancellable = true)
    private void luancher$seeThrough(BlockAndTintGetter level, BlockState state, Direction dir, BlockPos neighbor, CallbackInfoReturnable<Boolean> cir) {
        if (ClientFeature.XRAY.disabled()) return;
        try {
            if (XRay.seeThrough(level, neighbor)) cir.setReturnValue(true);
        } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
    }
}
