package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Hitboxes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Entity.Hitbox sizes become the entity's real (client) bounding box. */
@Mixin(Entity.class)
public abstract class EntityBoxMixin {
    @ModifyVariable(method = "setBoundingBox", at = @At("HEAD"), argsOnly = true)
    private AABB luancher$hitbox(AABB box) {
        if (ClientFeature.HITBOX.disabled()) return box;
        try {
            return Hitboxes.adjust((Entity) (Object) this, box);
        } catch (Throwable failure) { ClientFeature.HITBOX.fail(failure); return box; }
    }
}
