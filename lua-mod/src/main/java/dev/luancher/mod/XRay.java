package dev.luancher.mod;

import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * See-through blocks that keep their texture and collision (Block.Transparency and RenderService.SetXray).
 * The block stays a real block in the world; only the chunk mesh draws it translucent (or not at all),
 * and its neighbours draw the faces that touch it, so you can see through it.
 * Runs on chunk-builder threads, so everything here is thread-safe.
 */
public final class XRay {
    private XRay() {}

    /** Per-block transparency 0..1 set by scripts. */
    static final Map<Long, Float> BLOCKS = new ConcurrentHashMap<>();
    /** X-ray mode: every block not in KEEP gets xrayTransparency. */
    static volatile boolean xray;
    static volatile float xrayTransparency = 1f;
    /** Blocks x-ray keeps visible. Replaced as a whole (never modified), so chunk threads can read it without locks. */
    static volatile Set<Block> KEEP = Set.of();
    private record View(boolean enabled, Set<Block> keep, float transparency) {}
    private static final LocalLayers<View> views = new LocalLayers<>();

    /** Transparency of this block, 0 = normal. */
    public static float transparency(BlockPos pos, BlockState state) {
        if (state.isAir()) return 0;
        Float t = BLOCKS.get(pos.asLong());
        if (t != null) return t;
        if (xray && !KEEP.contains(state.getBlock())) return xrayTransparency;
        return 0;
    }

    public static boolean any() { return xray || !BLOCKS.isEmpty(); }

    /** Fluids are hidden by x-ray unless their block (minecraft:water, minecraft:lava ...) is on the keep list. */
    public static boolean hidesFluid(BlockPos pos, net.minecraft.world.level.material.FluidState fluid) {
        Float t = BLOCKS.get(pos.asLong());
        if (t != null) return t >= 0.5f;
        return xray && xrayTransparency >= 0.5f && !KEEP.contains(fluid.createLegacyBlock().getBlock());
    }

    /** True when the block at pos may be see-through, so it must not count as opaque for chunk culling. */
    public static boolean hidesOcclusion(BlockPos pos) { return xray || BLOCKS.containsKey(pos.asLong()); }

    /** Neighbour faces touching a see-through block must be drawn. */
    public static boolean seeThrough(BlockAndTintGetter level, BlockPos pos) {
        if (!any()) return false;
        BlockState st = level.getBlockState(pos);
        return transparency(pos, st) > 0.001f;
    }

    /** Wraps the chunk mesh output so this block's quads go to the translucent layer with lower alpha. */
    public static BlockQuadOutput fade(BlockQuadOutput out, float transparency) {
        int alpha = Math.max(0, Math.min(255, Math.round((1 - transparency) * 255)));
        return (x, y, z, quad, inst) -> {
            // The output runs later, outside SectionCompilerMixin's try block.
            BakedQuad result = quad;
            if (!ClientFeature.XRAY.disabled()) {
                try {
                    var converted = translucent(quad);
                    for (int i = 0; i < 4; i++) {
                        int c = inst.getColor(i);
                        int a = ((c >>> 24) * alpha) / 255;
                        inst.setColor(i, (a << 24) | (c & 0xFFFFFF));
                    }
                    result = converted;
                } catch (Throwable failure) { ClientFeature.XRAY.fail(failure); }
            }
            out.put(x, y, z, result, inst);
        };
    }

    private static BakedQuad translucent(BakedQuad q) {
        BakedQuad.MaterialInfo m = q.materialInfo();
        if (m.layer() == ChunkSectionLayer.TRANSLUCENT) return q;
        BakedQuad.MaterialInfo t = new BakedQuad.MaterialInfo(m.sprite(), ChunkSectionLayer.TRANSLUCENT, m.itemRenderType(),
            m.itemGlintRenderType(), m.itemGlintSpecialRenderType(), m.tintIndex(), m.shadeDirectionOverride(), m.lightEmission());
        return new BakedQuad(q.position0(), q.position1(), q.position2(), q.position3(),
            q.packedUV0(), q.packedUV1(), q.packedUV2(), q.packedUV3(), q.direction(), t);
    }

    // ------------------------------------------------------------------ changes from Lua (main thread)

    static void setBlock(BlockPos pos, double t) {
        long k = pos.asLong();
        if (t <= 0.001) {
            if (BLOCKS.remove(k) == null) return;
        } else {
            BLOCKS.put(k, (float) Math.min(1, t));
        }
        redraw(pos);
    }

    static void resetAll() {
        if (BLOCKS.isEmpty()) return;
        java.util.List<Long> keys = new java.util.ArrayList<>(BLOCKS.keySet());
        BLOCKS.clear();
        for (long k : keys) redraw(BlockPos.of(k));
    }

    static void setXray(LuaScript owner, boolean on, java.util.List<String> keep, double transparency) {
        java.util.Set<Block> k = new java.util.HashSet<>();
        for (String id : keep) BuiltInRegistries.BLOCK.getOptional(ServicesApi.id(id)).ifPresent(k::add);
        apply(views.put(owner, new View(on, Set.copyOf(k), (float) Math.max(0, Math.min(1, transparency)))));
    }

    private static void apply(View view) {
        KEEP = view.keep;
        xrayTransparency = view.transparency;
        xray = view.enabled;
        redrawAll();
    }

    static void finish(LuaScript owner) { views.end(owner, true); }

    static void releaseOwnedBy(LuaScript s) {
        if (views.end(s, false)) apply(views.get(new View(false, Set.of(), 1)));
    }

    static void forget() {
        BLOCKS.clear();
        views.clear();
        KEEP = Set.of();
        xrayTransparency = 1;
        xray = false;
    }

    /** Rebuilds every loaded chunk section within render distance. */
    private static void redrawAll() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        int r = mc.options.getEffectiveRenderDistance() + 1;
        int cx = mc.player.blockPosition().getX() >> 4, cz = mc.player.blockPosition().getZ() >> 4;
        mc.level.setSectionRangeDirty(cx - r, mc.level.getMinSectionY(), cz - r, cx + r, mc.level.getMaxSectionY(), cz + r);
    }

    private static void redraw(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        if (level != null) level.setSectionDirtyWithNeighbors(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }
}
