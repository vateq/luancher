package dev.luancher.mod.mixin;

import dev.luancher.mod.LuancherApi;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** GameService.Title.Set: the window title a script chose. */
@Mixin(Minecraft.class)
public abstract class TitleMixin {
    @Inject(method = "createTitle", at = @At("HEAD"), cancellable = true)
    private void luancher$title(CallbackInfoReturnable<String> cir) {
        String t = LuancherApi.customTitle;
        if (t != null) cir.setReturnValue(t);
    }
}
