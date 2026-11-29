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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-only world changes: deleted blocks ("nil instances"), transparent blocks, ghost blocks and entities,
 * and highlights. Nothing here sends packets; the server never learns about these changes.
 */
public final class WorldEdits {
    private WorldEdits() {}

    /** Blocks removed by scripts, keyed by position, with the state to restore. Order = getnilinstances() order. */
    static final LinkedHashMap<Long, BlockState> DELETED = new LinkedHashMap<>();
    /** Transparent blocks: position -> transparency 0..1 and the real state hidden underneath. */
    static final Map<Long, Transparent> TRANSPARENT = new HashMap<>();
    static final Map<Long, BlockState> GHOST_BLOCKS = new HashMap<>();
    static final List<Entity> GHOST_ENTITIES = new ArrayList<>();
    static final Map<Long, Integer> BLOCK_HIGHLIGHTS = new HashMap<>();
    static final Map<Integer, Integer> ENTITY_HIGHLIGHTS = new HashMap<>();
    private static int nextGhostId = -100000;

    record Transparent(BlockState state, double transparency, int color) {}

    private static ClientLevel level() {
        ClientLevel l = Minecraft.getInstance().level;
        if (l == null) throw new IllegalStateException("Not in a world");
        return l;
    }

    static BlockState realState(BlockPos pos) {
        long k = pos.asLong();
        if (DELETED.containsKey(k)) return DELETED.get(k);
        if (TRANSPARENT.containsKey(k)) return TRANSPARENT.get(k).state();
        return level().getBlockState(pos);
    }

    static void setClient(BlockPos pos, BlockState state) {
        level().setBlock(pos, state, 3);
    }

    static boolean delete(BlockPos pos) {
        long k = pos.asLong();
        if (DELETED.containsKey(k)) return false;
        BlockState state = realState(pos);
        if (state.isAir()) return false;
        TRANSPARENT.remove(k);
        DELETED.put(k, state);
        setClient(pos, Blocks.AIR.defaultBlockState());
        return true;
    }

    static boolean undelete(BlockPos pos) {
        BlockState state = DELETED.remove(pos.asLong());
        if (state == null) return false;
        setClient(pos, state);
        return true;
    }

    /**
     * 0 = normal block, 1 = invisible. In between, the block is hidden client-side and drawn as a
     * see-through tinted cube (Minecraft's renderer cannot fade real block textures).
     */
    /** 0 = normal block, 1 = invisible. The block keeps its texture and collision (see XRay). */
    static void setTransparency(BlockPos pos, double t) {
        if (DELETED.containsKey(pos.asLong())) throw new IllegalStateException("The block is deleted. Call UnDelete() first");
        XRay.setBlock(pos, Math.max(0, Math.min(1, t)));
    }

    static double transparency(BlockPos pos) {
        Float t = XRay.BLOCKS.get(pos.asLong());
        return t == null ? 0 : t;
    }

    static void ghostBlock(BlockPos pos, BlockState state) {
        long k = pos.asLong();
        GHOST_BLOCKS.putIfAbsent(k, level().getBlockState(pos));
        setClient(pos, state);
    }

    static int ghostEntity(Entity e) {
        e.setId(nextGhostId--);
        level().addEntity(e);
        GHOST_ENTITIES.add(e);
        return e.getId();
    }

    static void clearGhosts() {
        ClientLevel l = Minecraft.getInstance().level;
        if (l != null) {
            GHOST_BLOCKS.forEach((k, state) -> l.setBlock(BlockPos.of(k), state, 3));
            for (Entity e : GHOST_ENTITIES) l.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
        }
        GHOST_BLOCKS.clear();
        GHOST_ENTITIES.clear();
    }

    static void restoreAll() {
        ClientLevel l = Minecraft.getInstance().level;
        if (l != null) {
            DELETED.forEach((k, s) -> l.setBlock(BlockPos.of(k), s, 3));
            TRANSPARENT.forEach((k, t) -> l.setBlock(BlockPos.of(k), t.state(), 3));
        }
        DELETED.clear();
        TRANSPARENT.clear();
        BLOCK_HIGHLIGHTS.clear();
        ENTITY_HIGHLIGHTS.clear();
        clearGhosts();
    }

    /** Called when the world changes: everything client-only is gone anyway. */
    static void forget() {
        DELETED.clear();
        TRANSPARENT.clear();
        GHOST_BLOCKS.clear();
        GHOST_ENTITIES.clear();
        BLOCK_HIGHLIGHTS.clear();
        ENTITY_HIGHLIGHTS.clear();
    }

    /** Draws transparent blocks, highlights and hitbox outlines every frame (entities interpolated to the frame). */
    static void drawGizmos(float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (Map.Entry<Long, Transparent> e : TRANSPARENT.entrySet()) {
            double t = e.getValue().transparency();
            if (t >= 0.999) continue;
            int alpha = (int) Math.round((1 - t) * 255);
            int rgb = e.getValue().color() & 0xFFFFFF;
            Gizmos.cuboid(BlockPos.of(e.getKey()), GizmoStyle.strokeAndFill((alpha << 24) | rgb, 1f, (alpha << 24) | rgb));
        }
        for (Map.Entry<Long, Integer> e : BLOCK_HIGHLIGHTS.entrySet()) {
            Gizmos.cuboid(BlockPos.of(e.getKey()), GizmoStyle.strokeAndFill(0xFF000000 | e.getValue(), 2f, 0x40000000 | (e.getValue() & 0xFFFFFF))).setAlwaysOnTop();
        }
        for (Map.Entry<Integer, Integer> e : Hitboxes.VISIBLE.entrySet()) {
            Entity entity = mc.level.getEntity(e.getKey());
            if (entity == null || !entity.isAlive()) { Hitboxes.VISIBLE.remove(e.getKey()); continue; }
            Hitboxes.draw(Render3D.interpolatedBox(entity, pt), e.getValue(), Hitboxes.STYLES.get(e.getKey()));
        }
        Iterator<Map.Entry<Integer, Integer>> it = ENTITY_HIGHLIGHTS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Integer> e = it.next();
            Entity entity = mc.level.getEntity(e.getKey());
            if (entity == null || !entity.isAlive()) { it.remove(); continue; }
            AABB box = Render3D.interpolatedBox(entity, pt);
            Gizmos.cuboid(box, GizmoStyle.stroke(0xFF000000 | e.getValue(), 2f)).setAlwaysOnTop();
        }
    }
}
