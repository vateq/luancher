package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Render3DHook;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds Luancher's 3D drawings to this frame's gizmos, right before the frame's gizmos are finalized. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "finalizeGizmoCollection", at = @At("HEAD"))
    private void luancher$draw(CallbackInfo ci) {
        if (ClientFeature.GIZMOS.disabled()) return;
        try {
            if (!Render3DHook.active()) return;
            try (var c = ((LevelRenderer) (Object) this).collectPerFrameRenderThreadGizmos()) {
                Render3DHook.frame();
            }
        } catch (Throwable failure) { ClientFeature.GIZMOS.fail(failure); }
    }
}
