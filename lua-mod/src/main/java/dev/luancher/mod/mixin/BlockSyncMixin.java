package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.WorldEdits;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The server can confirm the exact same canonical BlockState that a script displayed locally. */
@Mixin(ClientLevel.class)
public abstract class BlockSyncMixin {
    // A pending prediction only updates the pending server value. Wait for syncBlockState in that case.
    @Inject(method = "setServerVerifiedBlockState", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z"))
    private void luancher$serverBlock(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        if (ClientFeature.BLOCK_SYNC.disabled()) return;
        try {
            WorldEdits.serverBlock((ClientLevel) (Object) this, pos);
        } catch (Throwable failure) { ClientFeature.BLOCK_SYNC.fail(failure); }
    }

    @Inject(method = "syncBlockState", at = @At("RETURN"))
    private void luancher$prediction(BlockPos pos, BlockState state, Vec3 player, CallbackInfo ci) {
        if (ClientFeature.BLOCK_SYNC.disabled()) return;
        try {
            WorldEdits.serverBlock((ClientLevel) (Object) this, pos);
        } catch (Throwable failure) { ClientFeature.BLOCK_SYNC.fail(failure); }
    }
}
