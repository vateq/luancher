package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** RenderService.SetNoRender: hides HUD overlays (pumpkin and powder snow, vignette, portal, nausea). */
@Mixin(Hud.class)
public abstract class NoRenderMixin {
    @Inject(method = "extractTextureOverlay", at = @At("HEAD"), cancellable = true)
    private void luancher$pumpkin(GuiGraphicsExtractor g, Identifier tex, float alpha, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderPumpkin")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }

    @Inject(method = "extractVignette", at = @At("HEAD"), cancellable = true)
    private void luancher$vignette(GuiGraphicsExtractor g, Entity e, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderVignette")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }

    @Inject(method = "extractPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void luancher$portal(GuiGraphicsExtractor g, float a, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderPortal")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }

    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void luancher$nausea(GuiGraphicsExtractor g, float a, CallbackInfo ci) {
        if (ClientFeature.HIDE.disabled()) return;
        try {
            if (PlayerMods.isOn("noRenderNausea")) ci.cancel();
        } catch (Throwable failure) { ClientFeature.HIDE.fail(failure); }
    }
}
