package dev.luancher.mod.mixin;

import net.minecraft.client.gui.components.LerpingBossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The progress a boss bar moves to (getProgress() is the animated value). */
@Mixin(LerpingBossEvent.class)
public interface LerpingBossAccessor {
    @Accessor("targetPercent") float luancher$target();
}
