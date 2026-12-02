package dev.luancher.mod.mixin;

import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The server's resource pack question, and the screen it goes back to. */
@Mixin(targets = "net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl$PackConfirmScreen")
public interface PackConfirmScreenAccessor {
    @Accessor("parentScreen") Screen luancher$parent();
}
