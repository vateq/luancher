package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.VersionSpoof;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** VersionService.SetVersion: the protocol number the handshake sends (server-list pings and joins). */
@Mixin(ClientIntentionPacket.class)
public abstract class HandshakeMixin {
    @Shadow @Final private ClientIntent intention;

    @ModifyArg(method = "write", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/network/FriendlyByteBuf;writeVarInt(I)Lnet/minecraft/network/FriendlyByteBuf;", ordinal = 0))
    private int luancher$protocol(int real) {
        if (ClientFeature.PROTOCOL.disabled()) return real;
        try {
            return VersionSpoof.protocolFor(real, intention == ClientIntent.STATUS);
        } catch (Throwable failure) { ClientFeature.PROTOCOL.fail(failure); return real; }
    }
}
