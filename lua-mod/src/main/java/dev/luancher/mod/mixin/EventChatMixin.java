package dev.luancher.mod.mixin;

import dev.luancher.mod.Events;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** EventService.OnChat / OnCommand: what you send, before it goes to the server. */
@Mixin(ClientPacketListener.class)
public abstract class EventChatMixin {
    @Inject(method = "sendChat", at = @At("HEAD"), cancellable = true)
    private void luancher$chat(String message, CallbackInfo ci) {
        ClientPacketListener self = (ClientPacketListener) (Object) this;
        if (Events.fire("chat", true, () -> self.sendChat(message), Events.data("message", message))) ci.cancel();
    }

    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true)
    private void luancher$command(String command, CallbackInfo ci) {
        ClientPacketListener self = (ClientPacketListener) (Object) this;
        if (Events.fire("command", true, () -> self.sendCommand(command), Events.data("message", command))) ci.cancel();
    }
}
