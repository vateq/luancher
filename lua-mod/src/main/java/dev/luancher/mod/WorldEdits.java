package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Client-only world changes: deleted blocks ("nil instances"), transparent blocks, ghost blocks and entities,
 * and highlights. Nothing here sends packets; the server never learns about these changes.
 */
public final class WorldEdits {
    private WorldEdits() {}

    /** Blocks removed by scripts, keyed by position, with the state to restore. Order = getnilinstances() order. */
    static final LinkedHashMap<Long, BlockState> DELETED = new LinkedHashMap<>();
    private record GhostBlock(BlockState state, long order) {}
    private static long order;
    private static final class BlockChanges {
        final BlockState original;
        final LinkedHashMap<LuaScript, GhostBlock> ghosts = new LinkedHashMap<>();
        // A zero marks an explicit UnDelete, which itself can fail along with its execution.
        final LocalLayers<Long> deletions = new LocalLayers<>();

        BlockState displayed;

        BlockChanges(BlockState original) { this.original = original; }

        boolean current(ClientLevel level, BlockPos pos) {
            return level != null && level.getBlockState(pos) == displayed;
        }

        boolean show(ClientLevel level, BlockPos pos, BlockState state) {
            // Vanilla returns false for an unchanged canonical state and for rejected writes.
            if (level.getBlockState(pos) != state) level.setBlock(pos, state, 3);
            if (level.getBlockState(pos) != state) return false;
            displayed = state;
            return true;
        }

        // Recompute only the position touched by a failed execution, preserving other owners' layers.
        void restore(long key, ClientLevel level) {
            long deletedAt = deletions.get(0L);
            BlockState visible = original;
            BlockState beforeDelete = original;
            for (var ghost : ghosts.values()) {
                if (ghost.order < deletedAt) beforeDelete = ghost.state;
                visible = ghost.state;
            }
            if (deletedAt != 0) {
                DELETED.put(key, beforeDelete);
                if (ghosts.isEmpty() || ghosts.lastEntry().getValue().order < deletedAt)
                    visible = Blocks.AIR.defaultBlockState();
            } else DELETED.remove(key);
            show(level, BlockPos.of(key), visible);
        }
    }
    private static final Map<Long, BlockChanges> edits = new HashMap<>();
    private static final Set<LuaScript> editing = new HashSet<>();
    static final Map<Entity, LuaScript> GHOST_ENTITIES = new java.util.IdentityHashMap<>();
    private record Position(double x, double y, double z) {
        static Position of(Entity e) { return new Position(e.getX(), e.getY(), e.getZ()); }
        void apply(Entity e) { e.snapTo(x, y, z, e.getYRot(), e.getXRot()); }
    }
    private static final Map<Entity, LocalLayers<Position>> positions = new java.util.IdentityHashMap<>();
    private static final Map<Entity, LuaScript> hidden = new java.util.IdentityHashMap<>();
    // Cache immutable geometry only for a block. Moving entities must be sampled each frame.
    static final class Highlight extends LinkedHashMap<LuaScript, Integer> {
        private AABB block;
        private GizmoStyle style;
        private int styled;

        private GizmoStyle style(int color) {
            if (style == null || styled != color) {
                styled = color;
                int stroke = 0xFF000000 | color;
                style = block == null ? GizmoStyle.stroke(stroke, 2f)
                    : GizmoStyle.strokeAndFill(stroke, 2f, 0x40000000 | (color & 0xFFFFFF));
            }
            return style;
        }

        // A hide needs a rollback layer only if there is another writer underneath it.
        private boolean update(LuaScript owner, int color) {
            if (size() == 1) {
                Integer own = get(owner);
                if (own != null && (color < 0 || own == color)) return color < 0;
            } else if (!isEmpty() && sequencedKeySet().getLast() == owner && sequencedValues().getLast() == color) return false;
            editing.add(owner);
            putLast(owner, color);
            return false;
        }
    }

    static final Map<Long, Highlight> BLOCK_HIGHLIGHTS = new HashMap<>();
    static final Map<Integer, Highlight> ENTITY_HIGHLIGHTS = new HashMap<>();
    private static final Map<Long, LinkedHashMap<LuaScript, Double>> transparency = new HashMap<>();
    private static int nextGhostId = -100000;

    private static ClientLevel level() {
        ClientLevel l = Minecraft.getInstance().level;
        if (l == null) throw new IllegalStateException("Not in a world");
        return l;
    }

    // A replacement by the server (or another mod) invalidates the entire local history for this cell.
    private static BlockChanges current(BlockPos pos) {
        long key = pos.asLong();
        BlockChanges changes = edits.get(key);
        if (changes != null && !changes.current(Minecraft.getInstance().level, pos)) {
            edits.remove(key);
            DELETED.remove(key);
            return null;
        }
        return changes;
    }

    public static void serverBlock(ClientLevel level, BlockPos pos) {
        if (edits.isEmpty() || Minecraft.getInstance().level != level) return;
        long key = pos.asLong();
        if (edits.remove(key) != null) DELETED.remove(key);
    }

    static void forgetChunk(int x, int z) {
        if (edits.isEmpty()) return;
        edits.keySet().removeIf(key -> {
            BlockPos pos = BlockPos.of(key);
            if ((pos.getX() >> 4) != x || (pos.getZ() >> 4) != z) return false;
            DELETED.remove(key);
            return true;
        });
    }

    static boolean deleted(BlockPos pos) {
        return DELETED.containsKey(pos.asLong()) && current(pos) != null;
    }

    static void checkDeleted() {
        for (long key : new java.util.ArrayList<>(DELETED.keySet())) current(BlockPos.of(key));
    }

    static BlockState realState(BlockPos pos) {
        if (!edits.isEmpty()) current(pos);
        long k = pos.asLong();
        if (DELETED.containsKey(k)) return DELETED.get(k);
        return level().getBlockState(pos);
    }

    static boolean delete(LuaScript owner, BlockPos pos) {
        long k = pos.asLong();
        BlockState state = realState(pos);
        if (DELETED.containsKey(k)) return false;
        if (state.isAir()) return false;
        BlockChanges changes = edits.computeIfAbsent(k, ignored -> new BlockChanges(state));
        if (!changes.show(level(), pos, Blocks.AIR.defaultBlockState())) {
            current(pos);
            return false;
        }
        editing.add(owner);
        changes.deletions.put(owner, ++order);
        DELETED.put(k, state);
        return true;
    }

    static boolean undelete(LuaScript owner, BlockPos pos) {
        BlockChanges changes = current(pos);
        if (changes == null || changes.deletions.get(0L) == 0) return false;
        editing.add(owner);
        changes.deletions.put(owner, 0L);
        changes.restore(pos.asLong(), level());
        return true;
    }

    /** 0 = normal block, 1 = invisible. The block keeps its texture and collision. */
    static void setTransparency(LuaScript owner, BlockPos pos, double t) {
        current(pos);
        long key = pos.asLong();
        if (DELETED.containsKey(key)) throw new IllegalStateException("The block is deleted. Call UnDelete() first");
        double value = Math.max(0, Math.min(1, t));
        if (value > 0.001 || transparency.containsKey(key)) {
            editing.add(owner);
            transparency.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).putLast(owner, value);
        }
        XRay.setBlock(pos, value);
    }

    static void resetTransparency() {
        transparency.clear();
        XRay.resetAll();
    }

    static void resetTransparency(LuaScript owner) {
        if (transparency.isEmpty()) return;
        editing.add(owner);
        transparency.values().forEach(values -> values.putLast(owner, 0d));
        XRay.resetAll();
    }

    static <K> void highlight(LuaScript owner, Map<K, Highlight> colors, K key, int color) {
        Highlight layers = colors.get(key);
        if (layers == null) {
            if (color < 0) return;
            layers = new Highlight();
            colors.put(key, layers);
        }
        if (layers.update(owner, color)) colors.remove(key);
    }

    static double transparency(BlockPos pos) {
        Float t = XRay.BLOCKS.get(pos.asLong());
        return t == null ? 0 : t;
    }

    static void ghostBlock(LuaScript owner, BlockPos pos, BlockState state) {
        current(pos);
        BlockChanges changes = edits.computeIfAbsent(pos.asLong(), ignored -> new BlockChanges(level().getBlockState(pos)));
        if (!changes.show(level(), pos, state)) {
            current(pos);
            throw new IllegalStateException("Minecraft rejected the local block at " + pos.toShortString());
        }
        editing.add(owner);
        changes.ghosts.putLast(owner, new GhostBlock(state, ++order));
    }

    private static void finishHighlight(LinkedHashMap<LuaScript, Integer> colors, LuaScript owner) {
        LuaScript.preserve(colors, owner);
        if (colors.getOrDefault(null, 0) < 0) colors.remove(null);
    }

    static void clearHighlights(LuaScript owner) {
        BLOCK_HIGHLIGHTS.values().removeIf(layers -> layers.update(owner, -1));
        ENTITY_HIGHLIGHTS.values().removeIf(layers -> layers.update(owner, -1));
    }

    static void end(LuaScript owner, boolean success) {
        if (!editing.remove(owner)) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (success) {
            BLOCK_HIGHLIGHTS.values().removeIf(colors -> { finishHighlight(colors, owner); return colors.isEmpty(); });
            ENTITY_HIGHLIGHTS.values().removeIf(colors -> { finishHighlight(colors, owner); return colors.isEmpty(); });
            transparency.values().removeIf(values -> {
                LuaScript.preserve(values, owner);
                if (values.getOrDefault(null, 1d) <= 0.001) values.remove(null);
                return values.isEmpty();
            });
            GHOST_ENTITIES.replaceAll((entity, script) -> script == owner ? null : script);
        } else {
            BLOCK_HIGHLIGHTS.values().removeIf(colors -> colors.remove(owner) != null && colors.isEmpty());
            ENTITY_HIGHLIGHTS.values().removeIf(colors -> colors.remove(owner) != null && colors.isEmpty());
            transparency.entrySet().removeIf(entry -> {
                var values = entry.getValue();
                if (values.remove(owner) == null) return false;
                XRay.setBlock(BlockPos.of(entry.getKey()), values.isEmpty() ? 0 : values.lastEntry().getValue());
                return values.isEmpty();
            });
            for (var entity : new java.util.ArrayList<>(GHOST_ENTITIES.keySet())) {
                if (GHOST_ENTITIES.get(entity) == owner) {
                    if (hidden.containsKey(entity) && level != null && level.getEntity(entity.getId()) == null)
                        EntityData.unloaded(entity.getId());
                    forgetEntity(entity);
                    removeGhost(level, entity);
                }
            }
        }
        for (var entry : new java.util.ArrayList<>(hidden.entrySet())) {
            if (entry.getValue() != owner) continue;
            Entity entity = entry.getKey();
            hidden.remove(entity);
            // Never replace a live entity that has reused this ID or UUID.
            if (success || level == null || level.getEntity(entity.getId()) != null || level.getEntity(entity.getUUID()) != null) {
                if (level != null && level.getEntity(entity.getId()) == null) EntityData.unloaded(entity.getId());
                forgetEntity(entity);
                continue;
            }
            ((dev.luancher.mod.mixin.EntityAccessor) entity).luancher$unsetRemoved();
            level.addEntity(entity);
        }
        positions.entrySet().removeIf(entry -> {
            var layers = entry.getValue();
            if (layers.end(owner, success)) layers.get(null).apply(entry.getKey());
            return !layers.hasPending();
        });
        edits.entrySet().removeIf(entry -> {
            BlockChanges changes = entry.getValue();
            boolean removed = changes.deletions.end(owner, success);
            if (success) LuaScript.preserve(changes.ghosts, owner);
            else removed |= changes.ghosts.remove(owner) != null;
            if (removed) {
                if (!changes.current(level, BlockPos.of(entry.getKey()))) {
                    DELETED.remove(entry.getKey());
                    return true;
                }
                changes.restore(entry.getKey(), level);
            }
            return changes.deletions.get(0L) == 0 && !changes.deletions.hasPending() && changes.ghosts.isEmpty();
        });
    }

    static int ghostEntity(LuaScript owner, Entity e) {
        e.setId(nextGhostId--);
        level().addEntity(e);
        editing.add(owner);
        GHOST_ENTITIES.put(e, owner);
        return e.getId();
    }

    static void moveGhost(LuaScript owner, Entity entity, double x, double y, double z) {
        if (!GHOST_ENTITIES.containsKey(entity)) throw new IllegalArgumentException("This is not a ghost entity");
        editing.add(owner);
        var layers = positions.computeIfAbsent(entity, ignored -> new LocalLayers<>());
        if (layers.empty()) layers.put(null, Position.of(entity));
        else layers.update(Position.of(entity));
        layers.put(owner, new Position(x, y, z)).apply(entity);
    }

    static void destroyGhost(LuaScript owner, int id) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity entity = level == null ? null : level.getEntity(id);
        if (entity == null || !GHOST_ENTITIES.containsKey(entity)) return;
        editing.add(owner);
        if (GHOST_ENTITIES.get(entity) == owner) forgetEntity(entity);
        else hidden.put(entity, owner);
        removeGhost(level, entity);
    }

    static void unloaded(Entity entity) {
        // Removing a ghost fires the Fabric unload event synchronously. Keep its effects during a reversible removal.
        if (hidden.containsKey(entity)) return;
        EntityData.unloaded(entity.getId());
        forgetEntity(entity);
    }

    private static void forgetEntity(Entity entity) {
        positions.remove(entity);
        hidden.remove(entity);
        GHOST_ENTITIES.remove(entity);
    }

    private static void removeGhost(ClientLevel level, Entity entity) {
        if (level != null && level.getEntity(entity.getId()) == entity)
            level.removeEntity(entity.getId(), Entity.RemovalReason.DISCARDED);
    }

    static void clearGhosts() {
        ClientLevel l = Minecraft.getInstance().level;
        edits.entrySet().removeIf(entry -> {
            BlockChanges changes = entry.getValue();
            if (!changes.current(l, BlockPos.of(entry.getKey()))) {
                DELETED.remove(entry.getKey());
                return true;
            }
            if (changes.ghosts.isEmpty()) return false;
            changes.ghosts.clear();
            changes.restore(entry.getKey(), l);
            return changes.deletions.get(0L) == 0;
        });
        // Removing the entity also fires Fabric's unload event, which drops the same map entry.
        for (Entity entity : new java.util.ArrayList<>(GHOST_ENTITIES.keySet())) removeGhost(l, entity);
        if (l != null) for (Entity entity : hidden.keySet())
            if (l.getEntity(entity.getId()) == null) EntityData.unloaded(entity.getId());
        GHOST_ENTITIES.clear();
        positions.clear();
        hidden.clear();
    }

    static void restoreAll() {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) {
            for (var entry : edits.entrySet()) {
                BlockPos pos = BlockPos.of(entry.getKey());
                var change = entry.getValue();
                if (change.current(level, pos) && change.displayed != change.original)
                    level.setBlock(pos, change.original, 3);
            }
            for (Entity entity : new java.util.ArrayList<>(GHOST_ENTITIES.keySet())) removeGhost(level, entity);
        }
        forget();
    }

    /** Called when the world changes: everything client-only is gone anyway. */
    static void forget() {
        DELETED.clear();
        edits.clear();
        editing.clear();
        transparency.clear();
        GHOST_ENTITIES.clear();
        positions.clear();
        hidden.clear();
        BLOCK_HIGHLIGHTS.clear();
        ENTITY_HIGHLIGHTS.clear();
    }

    /** Draws highlights and hitbox outlines every frame (entities interpolated to the frame). */
    static void drawGizmos(float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (var e : BLOCK_HIGHLIGHTS.entrySet()) {
            Highlight layers = e.getValue();
            int color = layers.sequencedValues().getLast();
            if (color < 0) continue;
            if (layers.block == null) layers.block = new AABB(BlockPos.of(e.getKey()));
            Gizmos.cuboid(layers.block, layers.style(color)).setAlwaysOnTop();
        }
        for (Map.Entry<Integer, Integer> e : Hitboxes.VISIBLE.entrySet()) {
            Entity entity = mc.level.getEntity(e.getKey());
            if (entity == null || !entity.isAlive()) { Hitboxes.VISIBLE.remove(e.getKey()); continue; }
            Hitboxes.draw(Render3D.interpolatedBox(entity, pt), e.getValue(), Hitboxes.STYLES.get(e.getKey()));
        }
        var it = ENTITY_HIGHLIGHTS.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            Entity entity = mc.level.getEntity(e.getKey());
            if (entity == null || !entity.isAlive()) { it.remove(); continue; }
            Highlight layers = e.getValue();
            int color = layers.sequencedValues().getLast();
            if (color < 0) continue;
            Gizmos.cuboid(Render3D.interpolatedBox(entity, pt), layers.style(color)).setAlwaysOnTop();
        }
    }
}
