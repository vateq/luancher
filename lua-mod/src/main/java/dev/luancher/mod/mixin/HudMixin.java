package dev.luancher.mod.mixin;

import dev.luancher.mod.HudApi;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** SidebarService / BossBarService / ActionBarService / TitleService .SetVisible(false) hide these HUD parts. */
@Mixin(Hud.class)
public abstract class HudMixin {
    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void luancher$sidebar(GuiGraphicsExtractor g, DeltaTracker d, CallbackInfo ci) { if (HudApi.hideSidebar) ci.cancel(); }

    @Inject(method = "extractBossOverlay", at = @At("HEAD"), cancellable = true)
    private void luancher$boss(GuiGraphicsExtractor g, DeltaTracker d, CallbackInfo ci) { if (HudApi.hideBossBars) ci.cancel(); }

    @Inject(method = "extractOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void luancher$actionbar(GuiGraphicsExtractor g, DeltaTracker d, CallbackInfo ci) { if (HudApi.hideActionBar) ci.cancel(); }

    @Inject(method = "extractTitle", at = @At("HEAD"), cancellable = true)
    private void luancher$title(GuiGraphicsExtractor g, DeltaTracker d, CallbackInfo ci) { if (HudApi.hideTitle) ci.cancel(); }
}
