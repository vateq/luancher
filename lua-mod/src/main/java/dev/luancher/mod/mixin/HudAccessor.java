package dev.luancher.mod.mixin;

import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads what the HUD shows now: the action bar text above the hotbar and the title / subtitle. */
@Mixin(Hud.class)
public interface HudAccessor {
    @Accessor("overlayMessageString") Component luancher$overlayMessage();
    @Accessor("overlayMessageTime") int luancher$overlayMessageTime();
    @Accessor("title") Component luancher$title();
    @Accessor("subtitle") Component luancher$subtitle();
    @Accessor("titleTime") int luancher$titleTime();
    @Accessor("titleTime") void luancher$setTitleTime(int remaining);
    @Accessor("titleFadeInTime") int luancher$titleFadeIn();
    @Accessor("titleStayTime") int luancher$titleStay();
    @Accessor("titleFadeOutTime") int luancher$titleFadeOut();
}
