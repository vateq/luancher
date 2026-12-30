package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** RenderService.SetNoRender: no fire or water overlay on the screen, and no totem animation. */
@Mixin(ScreenEffectRenderer.class)
public abstract class NoRenderScreenMixin {
    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true)
    private static void luancher$fire(PoseStack pose, SubmitNodeCollector c, TextureAtlasSprite s, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderFire")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }

    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true)
    private static void luancher$water(PlayerRenderState.WaterOverlay w, PoseStack pose, SubmitNodeCollector c, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderWater")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }

    @Inject(method = "renderItemActivationAnimation", at = @At("HEAD"), cancellable = true)
    private void luancher$totem(PlayerRenderState st, PoseStack pose, float partial, SubmitNodeCollector c, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderTotem")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }
}
