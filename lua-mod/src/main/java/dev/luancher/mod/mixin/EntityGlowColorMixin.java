package dev.luancher.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.Combat;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Entity:Glow(true, color): the glow outline (seen through walls) gets that color. */
@Mixin(Entity.class)
public abstract class EntityGlowColorMixin {
    @ModifyReturnValue(method = "getTeamColor", at = @At("RETURN"))
    private int luancher$glowColor(int color) {
        if (Combat.GLOW_COLORS.isEmpty()) return color;
        Integer c = Combat.GLOW_COLORS.get(((Entity) (Object) this).getId());
        return c != null ? c : color;
    }
}
