package net.minecraft.core.particles;

import net.minecraft.world.level.block.state.BlockState;

/** Skip the vanilla block registry codec in the menu process. */
public record BlockParticleOption(ParticleType<BlockParticleOption> getType, BlockState getState)
    implements ParticleOptions {}
