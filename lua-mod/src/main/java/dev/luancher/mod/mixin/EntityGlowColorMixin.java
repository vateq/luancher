package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.Combat;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Entity:Glow(true, color): the glow outline (seen through walls) gets that color. */
@Mixin(Entity.class)
public abstract class EntityGlowColorMixin {
    @ModifyReturnValue(method = "isCurrentlyGlowing", at = @At("RETURN"))
    private boolean luancher$glowing(boolean vanilla) {
        if (ClientFeature.GLOW.disabled()) return vanilla;
        try {
            return vanilla || Combat.localGlow((Entity) (Object) this);
        } catch (Throwable failure) { ClientFeature.GLOW.fail(failure); return vanilla; }
    }

    @ModifyReturnValue(method = "getTeamColor", at = @At("RETURN"))
    private int luancher$glowColor(int color) {
        if (ClientFeature.GLOW.disabled()) return color;
        try {
            if (Combat.GLOW_COLORS.isEmpty()) return color;
            Entity entity = (Entity) (Object) this;
            if (!Combat.localGlow(entity)) return color;
            Integer c = Combat.GLOW_COLORS.get(entity.getId());
            return c != null ? c : color;
        } catch (Throwable failure) { ClientFeature.GLOW.fail(failure); return color; }
    }
}
