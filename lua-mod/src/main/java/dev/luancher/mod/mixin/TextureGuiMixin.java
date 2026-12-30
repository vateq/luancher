package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Textures;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** TextureService.SetItemImage: a PNG picture drawn instead of the item in menus and the hotbar. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class TextureGuiMixin {
    @Inject(method = "item(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;III)V",
        at = @At("HEAD"), cancellable = true)
    private void luancher$image(LivingEntity owner, Level level, ItemStack stack, int x, int y, int seed, CallbackInfo ci) {
        if (ClientFeature.TEXTURES.disabled()) return;
        try {
            if (Textures.drawGui((GuiGraphicsExtractor) (Object) this, stack, x, y)) ci.cancel();
        } catch (Throwable failure) { ClientFeature.TEXTURES.fail(failure); }
    }
}
