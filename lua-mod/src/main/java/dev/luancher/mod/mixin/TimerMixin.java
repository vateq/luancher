package dev.luancher.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** PlayerService.SetTimer(2): the client ticks faster (2 = twice as fast). Servers can notice the extra move packets. */
@Mixin(Minecraft.class)
public abstract class TimerMixin {
    @ModifyReturnValue(method = "getTickTargetMillis", at = @At("RETURN"))
    private float luancher$timer(float millis) {
        double t = PlayerMods.value("timer", 1);
        return t > 0.01 && Math.abs(t - 1) > 0.001 ? (float) (millis / t) : millis;
    }
}
