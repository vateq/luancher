package dev.luancher.mod.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.luancher.mod.PacketHooks;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Intercept only the client side. Keep the original connection, flush flag and completion listener. */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
    private boolean luancher$client() {
        return ((Connection) (Object) this).getReceiving() == PacketFlow.CLIENTBOUND;
    }

    @Inject(method = "setupInboundProtocol", at = @At("RETURN"))
    private void luancher$protocol(ProtocolInfo<?> info, PacketListener listener, CallbackInfo ci) {
        if (luancher$client()) PacketHooks.connectionEvent(this, "Phase", info.id(), null, 0, null);
    }

    // Only the once-per-connection notification carries the final reason, including a transport failure.
    @WrapOperation(method = "handleDisconnection", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/network/PacketListener;onDisconnect(Lnet/minecraft/network/DisconnectionDetails;)V"))
    private void luancher$closed(PacketListener listener, DisconnectionDetails details, Operation<Void> original) {
        if (luancher$client()) PacketHooks.connectionEvent(this, "Disconnected", listener.protocol(), null, 0, details.reason());
        original.call(listener, details);
    }

    @WrapMethod(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V")
    private void luancher$send(Packet<?> packet, ChannelFutureListener listener, boolean flush, Operation<Void> original) {
        Packet<?> result = luancher$client() ? PacketHooks.onOutgoing(packet) : packet;
        if (result != null) original.call(result, listener, flush);
    }

    // After shouldHandleMessage, inside vanilla's error handling and packet accounting.
    @WrapOperation(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;genericsFtw(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V"))
    private void luancher$receive(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        Packet<?> result = luancher$client() ? PacketHooks.onIncoming(packet, listener) : packet;
        if (result instanceof ClientboundTransferPacket transfer && luancher$client())
            PacketHooks.connectionEvent(this, "Transfer", listener.protocol(), transfer.host(), transfer.port(), null);
        if (result != null) original.call(result, listener);
    }
}
