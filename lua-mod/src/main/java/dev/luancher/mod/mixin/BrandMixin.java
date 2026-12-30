package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.VersionSpoof;
import net.minecraft.client.ClientBrandRetriever;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** VersionService.SetBrand: the client brand servers see (minecraft:brand), also on F3. */
@Mixin(ClientBrandRetriever.class)
public abstract class BrandMixin {
    @Inject(method = "getClientModName", at = @At("HEAD"), cancellable = true, remap = false)
    private static void luancher$brand(CallbackInfoReturnable<String> cir) {
        if (ClientFeature.BRAND.disabled()) return;
        try {
            String b = VersionSpoof.brand;
            if (b != null) cir.setReturnValue(b);
        } catch (Throwable failure) { ClientFeature.BRAND.fail(failure); }
    }
}
