package dev.luancher.mod.mixin;

import dev.luancher.mod.Textures;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** TextureService.SetItemTexture: the item is drawn with another item's model. */
@Mixin(ItemModelResolver.class)
public abstract class TextureModelMixin {
    @ModifyVariable(method = "appendItemLayers", at = @At("HEAD"), argsOnly = true)
    private ItemStack luancher$swap(ItemStack stack) { return Textures.swap(stack); }
}
