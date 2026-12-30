package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.luancher.mod.PlayerMods;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** PlayerService.SetTimer(2): the client ticks faster (2 = twice as fast). Servers can notice the extra move packets. */
@Mixin(Minecraft.class)
public abstract class TimerMixin {
    // Ignore the delay only for the held-use check. Vanilla still counts it
    // down normally, so disabling FastPlace immediately restores the remainder.
    @ModifyExpressionValue(method = "handleKeybinds", at = @At(value = "FIELD",
        target = "Lnet/minecraft/client/Minecraft;rightClickDelay:I", opcode = org.objectweb.asm.Opcodes.GETFIELD))
    private int luancher$placeDelay(int delay) {
        if (delay == 0 || ClientFeature.PLAYER.disabled()) return delay;
        try {
            return PlayerMods.isOn("fastPlace") ? 0 : delay;
        } catch (Throwable failure) { ClientFeature.PLAYER.fail(failure); return delay; }
    }

    @ModifyReturnValue(method = "getTickTargetMillis", at = @At("RETURN"))
    private float luancher$timer(float millis) {
        if (ClientFeature.TIMER.disabled()) return millis;
        try {
            double t = PlayerMods.value("timer", 1);
            if (!(t > 0.01) || Math.abs(t - 1) <= 0.001 || !Double.isFinite(t)) return millis;
            float result = (float) (millis / t);
            return result > 0 && Float.isFinite(result) ? result : millis;
        } catch (Throwable failure) { ClientFeature.TIMER.fail(failure); return millis; }
    }
}
