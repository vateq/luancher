package net.minecraft.client.multiplayer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;

public class ClientLevel extends net.minecraft.world.level.Level {
    private final java.util.Map<Integer, Entity> entities = new java.util.HashMap<>();
    private final java.util.Map<Long, BlockState> blocks = new java.util.HashMap<>();
    private final BlockState base = new BlockState(false);
    public long time;
    public boolean rain;
    public long getDefaultClockTime() { return time; }
    public boolean isRaining() { return rain; }
    public boolean isThundering() { return false; }
    private final java.util.List<net.minecraft.client.player.AbstractClientPlayer> players = new java.util.ArrayList<>();
    public java.util.List<net.minecraft.client.player.AbstractClientPlayer> players() { return players; }
    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension() {
        var id = net.minecraft.resources.Identifier.withDefaultNamespace("overworld");
        return net.minecraft.resources.ResourceKey.create(net.minecraft.resources.ResourceKey.createRegistryKey(id), id);
    }
    private final net.minecraft.world.scores.Scoreboard board = new net.minecraft.world.scores.Scoreboard();
    public net.minecraft.world.scores.Scoreboard getScoreboard() { return board; }
    public void addEntity(Entity entity) {
        removeEntity(entity.getId(), Entity.RemovalReason.DISCARDED);
        entities.put(entity.getId(), entity);
        if (entity instanceof net.minecraft.client.player.AbstractClientPlayer player) players.add(player);
    }
    public Entity getEntity(java.util.UUID uuid) {
        for (var e : entities.values()) if (e.getUUID().equals(uuid)) return e;
        return null;
    }
    public Entity getEntity(int id) { return entities.get(id); }
    public void removeEntity(int id, Entity.RemovalReason reason) {
        var old = entities.remove(id);
        if (old != null) {
            old.removed = true;
            players.remove(old);
        }
    }
    public int getMinSectionY() { return -4; }
    public int getMaxSectionY() { return 19; }
    public void setSectionRangeDirty(int a, int b, int c, int d, int e, int f) {}
    public void setSectionDirtyWithNeighbors(int x, int y, int z) {}
    public BlockState state = base;
    public BlockState getBlockState(BlockPos pos) {
        if (pos.getY() < -64 || pos.getY() > 319) return net.minecraft.world.level.block.Blocks.VOID_AIR.defaultBlockState();
        return pos.asLong() == 0 ? state : blocks.getOrDefault(pos.asLong(), base);
    }
    public boolean setBlock(BlockPos pos, BlockState block, int flags) {
        if (pos.getY() < -64 || pos.getY() > 319 || block == getBlockState(pos)) return false;
        if (pos.asLong() == 0) state = block;
        else if (block == base) blocks.remove(pos.asLong());
        else blocks.put(pos.asLong(), block);
        return true;
    }
}
