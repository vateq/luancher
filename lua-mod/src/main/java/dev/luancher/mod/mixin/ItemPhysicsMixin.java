package dev.luancher.mod.mixin;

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
        if (!PlayerMods.isOn("itemPhysics")) { op.call(pose, x, y, z); return; }
        var box = st.item.getModelBoundingBox();
        // flat items: just above the ground; blocks: standing on it
        op.call(pose, x, luancher$flat(st) ? 0.02f : (float) (-box.minY), z);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;rotate(Lcom/mojang/math/Axis;F)V"))
    private void luancher$noSpin(PoseStack pose, Axis axis, float angle, Operation<Void> op, @Local(argsOnly = true) ItemEntityRenderState st) {
        if (!PlayerMods.isOn("itemPhysics")) { op.call(pose, axis, angle); return; }
        // a fixed turn from the item's seed, so piles look natural
        op.call(pose, Axis.YP, (float) ((st.seed & 0xFFFF) % 360) * ((float) Math.PI / 180f));
        if (luancher$flat(st)) op.call(pose, Axis.XP, (float) Math.PI / 2f);
    }
}
