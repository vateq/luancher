package dev.luancher.mod.mixin;

import dev.luancher.mod.VersionSpoof;
import net.minecraft.WorldVersion;
import net.minecraft.client.gui.components.debug.DebugEntryVersion;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** VersionService.SetVersion: the version name on the title screen and on F3. */
@Mixin({TitleScreen.class, DebugEntryVersion.class})
public abstract class VersionTextMixin {
    @Redirect(method = {"extractRenderState", "display"}, require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/WorldVersion;name()Ljava/lang/String;"))
    private String luancher$name(WorldVersion v) {
        return VersionSpoof.shownName(v.name());
    }
}
