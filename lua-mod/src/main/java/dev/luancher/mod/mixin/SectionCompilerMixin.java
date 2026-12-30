package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.luancher.mod.XRay;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Draws see-through blocks (Block.Transparency, X-ray) translucent while keeping them real blocks. */
@Mixin(SectionCompiler.class)
public abstract class SectionCompilerMixin {
    @WrapOperation(method = "compile", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/block/ModelBlockRenderer;tesselateBlock(Lnet/minecraft/client/renderer/block/BlockQuadOutput;FFFLnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;J)V"))
    private void luancher$fade(ModelBlockRenderer renderer, BlockQuadOutput out, float x, float y, float z, BlockAndTintGetter level,
                               BlockPos pos, BlockState state, BlockStateModel model, long seed, Operation<Void> original) {
        if (!ClientFeature.XRAY.disabled()) {
            try {
                if (XRay.any()) {
                    float t = XRay.transparency(pos, state);
                    if (t >= 0.999f) return;
                    if (t > 0.001f) out = XRay.fade(out, t);
                }
            } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
        }
        original.call(renderer, out, x, y, z, level, pos, state, model, seed);
    }

    /** X-ray also hides fluids (water, lava, waterlogged blocks) that are not on the keep list. */
    @WrapOperation(method = "compile", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/block/FluidRenderer;tesselate(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/client/renderer/block/FluidRenderer$Output;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"))
    private void luancher$fluid(net.minecraft.client.renderer.block.FluidRenderer renderer, BlockAndTintGetter level, BlockPos pos,
                                net.minecraft.client.renderer.block.FluidRenderer.Output out, BlockState state,
                                net.minecraft.world.level.material.FluidState fluid, Operation<Void> original) {
        if (!ClientFeature.XRAY.disabled()) {
            try {
                if (XRay.any() && XRay.hidesFluid(pos, fluid)) return;
            } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
        }
        original.call(renderer, level, pos, out, state, fluid);
    }

    /** X-ray also hides chests, signs, beds and other block entities that are not on the keep list. */
    @WrapOperation(method = "compile", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/chunk/SectionCompiler;handleBlockEntity(Lnet/minecraft/client/renderer/chunk/SectionCompiler$Results;Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
    private void luancher$blockEntity(SectionCompiler self, SectionCompiler.Results results, net.minecraft.world.level.block.entity.BlockEntity be,
                                      Operation<Void> original) {
        if (!ClientFeature.XRAY.disabled()) {
            try {
                if (XRay.any() && XRay.transparency(be.getBlockPos(), be.getBlockState()) >= 0.5f) return;
            } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
        }
        original.call(self, results, be);
    }

    /** A see-through block must not hide the chunk sections behind it. */
    @WrapOperation(method = "compile", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/chunk/VisGraph;setOpaque(Lnet/minecraft/core/BlockPos;)V"))
    private void luancher$notOpaque(VisGraph graph, BlockPos pos, Operation<Void> original) {
        if (!ClientFeature.XRAY.disabled()) {
            try {
                if (XRay.any() && XRay.hidesOcclusion(pos)) return;
            } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
        }
        original.call(graph, pos);
    }
}
