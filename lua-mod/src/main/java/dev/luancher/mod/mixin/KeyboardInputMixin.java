package dev.luancher.mod.mixin;

import dev.luancher.mod.CameraHooks;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin {
    /** In freecam WASD moves the camera, so the player stands still. */
    @Inject(method = "tick", at = @At("TAIL"))
    private void luancher$freecam(CallbackInfo ci) {
        if (!CameraHooks.freecam()) return;
        ClientInput self = (ClientInput) (Object) this;
        self.keyPresses = Input.EMPTY;
        ((ClientInputAccessor) self).luancher$setMoveVector(Vec2.ZERO);
    }
}
