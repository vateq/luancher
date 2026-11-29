package dev.luancher.mod.mixin;

import dev.luancher.mod.PacketHooks;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** PacketService: observe, block and change the client's packets. The integrated server's connections are left alone. */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
    private boolean luancher$client() {
        return ((Connection) (Object) this).getReceiving() == PacketFlow.CLIENTBOUND;
    }

    @ModifyVariable(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"), argsOnly = true)
    private Packet<?> luancher$modify(Packet<?> packet) {
        return luancher$client() ? PacketHooks.modifyOutgoing(packet) : packet;
    }

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"), cancellable = true)
    private void luancher$onSend(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (luancher$client() && PacketHooks.onOutgoing(packet)) ci.cancel();
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void luancher$onReceive(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
        if (luancher$client() && PacketHooks.onIncoming(packet)) ci.cancel();
    }
}
