package dev.luancher.mod.mixin;

import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.server.dialog.Dialog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** DialogService: the dialog data behind an open dialog screen. */
@Mixin(DialogScreen.class)
public interface DialogScreenAccessor {
    @Accessor("dialog") Dialog luancher$dialog();
}
