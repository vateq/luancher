package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.VersionSpoof;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.components.debug.DebugEntryVersion;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** VersionService.SetVersion: the version name on the title screen and on F3. */
@Mixin({TitleScreen.class, DebugEntryVersion.class})
public abstract class VersionTextMixin {
    @ModifyExpressionValue(method = {"extractRenderState", "display"}, require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/WorldVersion;name()Ljava/lang/String;"))
    private String luancher$name(String vanilla) {
        if (ClientFeature.VERSION.disabled()) return vanilla;
        try {
            return VersionSpoof.shownName(vanilla);
        } catch (Throwable failure) { ClientFeature.VERSION.fail(failure); return vanilla; }
    }
}
