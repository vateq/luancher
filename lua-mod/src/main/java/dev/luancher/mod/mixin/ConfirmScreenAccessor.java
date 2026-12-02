package dev.luancher.mod.mixin;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** GameService.AcceptResourcePack: answers "Yes" on the server's resource pack question. */
@Mixin(ConfirmScreen.class)
public interface ConfirmScreenAccessor {
    @Accessor("callback") BooleanConsumer luancher$callback();
}
