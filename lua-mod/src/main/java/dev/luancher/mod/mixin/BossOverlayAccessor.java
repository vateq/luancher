package dev.luancher.mod.mixin;

import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.UUID;

/** The boss bars the client shows (from the server, plus the ones scripts add). */
@Mixin(BossHealthOverlay.class)
public interface BossOverlayAccessor {
    @Accessor("events") Map<UUID, LerpingBossEvent> luancher$events();
}
