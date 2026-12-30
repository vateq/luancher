package net.minecraft.client.gui.components;

import dev.luancher.mod.mixin.BossOverlayAccessor;
import java.util.*;

public class BossHealthOverlay implements BossOverlayAccessor {
    private final Map<UUID, LerpingBossEvent> events = new LinkedHashMap<>();
    public Map<UUID, LerpingBossEvent> luancher$events() { return events; }
}
