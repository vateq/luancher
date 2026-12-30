package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.ParticleEvents;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin implements ParticleEvents.Installed {
    @ModifyReturnValue(method = "createParticle", at = @At("RETURN"))
    private Particle luancher$particle(Particle particle, ParticleOptions options, double x, double y, double z,
                                       double dx, double dy, double dz) {
        if (ClientFeature.PARTICLES.disabled()) return particle;
        try {
            if (particle != null && ParticleEvents.active()) ParticleEvents.onSpawn(options, x, y, z, dx, dy, dz);
            return particle;
        } catch (Throwable failure) { ClientFeature.PARTICLES.fail(failure); return particle; }
    }
}
