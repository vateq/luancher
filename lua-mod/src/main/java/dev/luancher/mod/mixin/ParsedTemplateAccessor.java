package dev.luancher.mod.mixin;

import net.minecraft.server.dialog.action.ParsedTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** DialogService: the command template of a dialog button ("/tp $(x) 0 0"). */
@Mixin(ParsedTemplate.class)
public interface ParsedTemplateAccessor {
    @Accessor("raw") String luancher$raw();
}
