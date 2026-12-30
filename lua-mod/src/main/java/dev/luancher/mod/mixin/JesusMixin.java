package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** PlayerService.SetJesus: water and lava are solid for the player, so it walks on them. Sneak to go in. */
@Mixin(LiquidBlock.class)
public abstract class JesusMixin {
    @Inject(method = "getCollisionShape", at = @At("HEAD"), cancellable = true)
    private void luancher$jesus(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx, CallbackInfoReturnable<VoxelShape> cir) {
        if (ClientFeature.COLLISION.disabled()) return;
        try {
            if (!ClientFeature.onClientThread()) return;
            if (!PlayerMods.isOn("jesus") || !(ctx instanceof EntityCollisionContext ec)) return;
            var p = Minecraft.getInstance().player;
            if (p == null || ec.getEntity() != p || !p.isAlive() || p.isPassenger() || p.isFallFlying()
                    || p.isShiftKeyDown() || p.isInWater() || p.isInLava()) return;
            if (p.getY() < pos.getY() + 0.9) return;   // only from above
            cir.setReturnValue(Shapes.block());
        } catch (Throwable failure) { ClientFeature.COLLISION.fail(failure); }
    }
}
