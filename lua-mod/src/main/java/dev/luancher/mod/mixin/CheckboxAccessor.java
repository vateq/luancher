package dev.luancher.mod.mixin;

import net.minecraft.client.gui.components.Checkbox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** DialogService.SetInput: ticks or unticks a dialog checkbox. */
@Mixin(Checkbox.class)
public interface CheckboxAccessor {
    @Accessor("selected") void luancher$setSelected(boolean on);
}
