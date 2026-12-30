package net.minecraft.core.particles;

import com.mojang.serialization.MapCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/** Real option constructors, no registration in Minecraft's global registries. */
public class ParticleTypes {
    private static <T extends ParticleOptions> ParticleType<T> type() {
        return new ParticleType<>(false) {
            public MapCodec<T> codec() { throw new AssertionError(); }
            public StreamCodec<RegistryFriendlyByteBuf, T> streamCodec() { throw new AssertionError(); }
        };
    }
    public static final ParticleType<DustParticleOptions> DUST = type();
    public static final ParticleType<DustColorTransitionOptions> DUST_COLOR_TRANSITION = type();
    public static final ParticleType<BlockParticleOption> BLOCK = type(), BLOCK_MARKER = type(),
        BLOCK_CRUMBLE = type(), DUST_PILLAR = type(), FALLING_DUST = type();
    public static final ParticleType<ColorParticleOption> ENTITY_EFFECT = type(), TINTED_LEAVES = type(), FLASH = type();
}
