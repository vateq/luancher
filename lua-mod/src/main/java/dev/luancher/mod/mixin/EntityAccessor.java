package dev.luancher.mod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityAccessor {
    @Invoker("unsetRemoved")
    void luancher$unsetRemoved();

    @Invoker("makeBoundingBox")
    AABB luancher$makeBoundingBox();
}
