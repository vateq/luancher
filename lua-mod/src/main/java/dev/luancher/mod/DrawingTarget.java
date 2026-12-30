package dev.luancher.mod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

/** An entity anchor must never follow an unrelated mob that recycled a numeric ID. */
record DrawingTarget(UUID uuid, long session) {
    private static long currentSession;

    static DrawingTarget capture(int id) {
        var level = LuaApi.mc().level;
        Entity entity = level == null ? null : level.getEntity(id);
        return new DrawingTarget(entity == null ? null : entity.getUUID(), currentSession);
    }

    Entity resolve(ClientLevel level) {
        if (level == null || uuid == null || session != currentSession) return null;
        var entity = level.getEntity(uuid);
        return entity == null || entity.isRemoved() ? null : entity;
    }

    static void disconnect() { currentSession++; }
}
