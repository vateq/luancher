package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** RenderService.SetItemPhysics(true): items on the ground lie flat and do not bob or spin. */
@Mixin(ItemEntityRenderer.class)
public abstract class ItemPhysicsMixin {
    private static boolean luancher$flat(ItemEntityRenderState st) {
        var box = st.item.getModelBoundingBox();
        return box.maxZ - box.minZ < 0.2;
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"))
    private void luancher$noBob(PoseStack pose, float x, float y, float z, Operation<Void> op, @Local(argsOnly = true) ItemEntityRenderState st) {
        if (!ClientFeature.ITEM_PHYSICS.disabled()) {
            try {
                if (PlayerMods.isOn("itemPhysics")) y = luancher$flat(st) ? 0.02f : (float) -st.item.getModelBoundingBox().minY;
            } catch (Throwable failure) { ClientFeature.ITEM_PHYSICS.fail(failure); }
        }
        op.call(pose, x, y, z);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;rotate(Lcom/mojang/math/Axis;F)V"))
    private void luancher$noSpin(PoseStack pose, Axis axis, float angle, Operation<Void> op, @Local(argsOnly = true) ItemEntityRenderState st) {
        boolean flat = false;
        if (!ClientFeature.ITEM_PHYSICS.disabled()) {
            try {
                if (PlayerMods.isOn("itemPhysics")) {
                    flat = luancher$flat(st);
                    axis = Axis.YP;
                    angle = (st.seed & 0xFFFF) % 360 * ((float) Math.PI / 180f);
                }
            } catch (Throwable failure) { ClientFeature.ITEM_PHYSICS.fail(failure); }
        }
        op.call(pose, axis, angle);
        if (flat) op.call(pose, Axis.XP, (float) Math.PI / 2f);
    }
}
