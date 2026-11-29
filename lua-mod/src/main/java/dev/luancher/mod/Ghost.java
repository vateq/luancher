package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

/** GhostService client-only changes: your own name as only your client shows it. */
public final class Ghost {
    private Ghost() {}

    static volatile String name;

    public static Component nameFor(Player p) {
        String n = name;
        if (n == null) return null;
        Minecraft mc = Minecraft.getInstance();
        return p == mc.player ? Component.literal(n) : null;
    }

    public static Component nameFor(UUID id) {
        String n = name;
        if (n == null || id == null) return null;
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && id.equals(mc.player.getUUID()) ? Component.literal(n) : null;
    }
}
