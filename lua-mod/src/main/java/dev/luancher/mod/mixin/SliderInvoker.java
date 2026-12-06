package dev.luancher.mod.mixin;

import net.minecraft.client.gui.components.AbstractSliderButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** DialogService.SetInput: moves a dialog slider (0-1), which updates its text and value. */
@Mixin(AbstractSliderButton.class)
public interface SliderInvoker {
    @Invoker("setValue") void luancher$setValue(double value);
}
