package dev.luancher.mod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import party.iroiro.luajava.Lua;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static dev.luancher.mod.LuaApi.*;

/** Segment query for scripts that need to distinguish fluid, block, entity and unobserved terrain. */
final class WorldTrace {
    private WorldTrace() {}

    private record Hit(String kind, Vec3 point, BlockPos pos, String id, BlockHitResult block, Entity entity) {
        Map<String, Object> data(Vec3 from) {
            var out = new LinkedHashMap<String, Object>();
            out.put("Kind", kind);
            out.put("Distance", from.distanceTo(point));
            out.put("X", point.x);
            out.put("Y", point.y);
            out.put("Z", point.z);
            if (id != null) out.put("Type", id);
            if (pos != null) {
                out.put("BlockX", pos.getX());
                out.put("BlockY", pos.getY());
                out.put("BlockZ", pos.getZ());
            }
            if (block != null) {
                out.put("Face", block.getDirection().getSerializedName());
                out.put("Inside", block.isInside());
            }
            if (entity != null) {
                out.put("Id", entity.getId());
                out.put("UUID", entity.getUUID().toString());
            }
            return out;
        }
    }

    static ClipContext.Block shape(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "collision" -> ClipContext.Block.COLLIDER;
            case "outline" -> ClipContext.Block.OUTLINE;
            case "visual" -> ClipContext.Block.VISUAL;
            default -> throw new IllegalArgumentException("Expected Collision, Outline or Visual");
        };
    }

    static ClipContext.Fluid fluid(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "none" -> ClipContext.Fluid.NONE;
            case "source" -> ClipContext.Fluid.SOURCE_ONLY;
            case "any" -> ClipContext.Fluid.ANY;
            case "water" -> ClipContext.Fluid.WATER;
            default -> throw new IllegalArgumentException("Expected None, Source, Any or Water");
        };
    }

    private enum Entities {
        NONE, PICKABLE, LIVING, ALL;

        boolean matches(Entity e) {
            if (e.isSpectator() || e.isRemoved()) return false;
            return switch (this) {
                case NONE -> false;
                case PICKABLE -> e.isPickable();
                case LIVING -> e instanceof LivingEntity;
                case ALL -> true;
            };
        }
    }

    private static Vec3 vector(Lua l, int first) {
        for (int i = first; i < first + 3; i++)
            if (!l.isNumber(i)) throw new IllegalArgumentException("Expected a numeric origin and direction");
        return new Vec3(l.toNumber(first), l.toNumber(first + 1), l.toNumber(first + 2));
    }

    static Vec3 endpoint(Vec3 from, Vec3 direction) {
        double length = direction.lengthSqr();
        if (!(length > 0 && length <= 256 * 256))
            throw new IllegalArgumentException("Trace length must be positive and at most 256 blocks");
        Vec3 to = from.add(direction);
        WorldData.coordinate(from.x);
        WorldData.coordinate(from.y);
        WorldData.coordinate(from.z);
        WorldData.coordinate(to.x);
        WorldData.coordinate(to.y);
        WorldData.coordinate(to.z);
        return to;
    }

    private static Hit sample(ClientLevel level, ClipContext context, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos)) return null;
        Vec3 from = context.getFrom(), to = context.getTo();
        if (WorldData.chunk(level, pos.getX(), pos.getZ()) == null) {
            Vec3 entry = entryPoint(from, to, pos);
            return entry == null ? null : new Hit("Unloaded", entry, pos.immutable(), null, null, null);
        }
        var state = level.getBlockState(pos);
        var fluid = state.getFluidState();
        var solid = level.clipWithInteractionOverride(from, to, pos, context.getBlockShape(state, level, pos), state);
        var liquid = context.getFluidShape(fluid, level, pos).clip(from, to, pos);
        if (liquid != null && (solid == null || from.distanceToSqr(liquid.getLocation()) < from.distanceToSqr(solid.getLocation())))
            return new Hit("Fluid", liquid.getLocation(), pos.immutable(),
                BuiltInRegistries.FLUID.getKey(fluid.getType()).toString(), liquid, null);
        return solid == null ? null : new Hit("Block", solid.getLocation(), pos.immutable(),
            BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), solid, null);
    }

    static Vec3 entryPoint(Vec3 from, Vec3 to, BlockPos cell) {
        // Vanilla also visits cells touched just behind the origin. A boundary touch alone is not unknown terrain.
        double near = 0, far = 1;
        for (int axis = 0; axis < 3; axis++) {
            double a = axis == 0 ? from.x : axis == 1 ? from.y : from.z;
            double delta = (axis == 0 ? to.x : axis == 1 ? to.y : to.z) - a;
            int lo = axis == 0 ? cell.getX() : axis == 1 ? cell.getY() : cell.getZ();
            if (delta == 0) {
                if (a < lo || a >= lo + 1) return null;
                continue;
            }
            double t1 = (lo - a) / delta, t2 = (lo + 1 - a) / delta;
            near = Math.max(near, Math.min(t1, t2));
            far = Math.min(far, Math.max(t1, t2));
            if (near >= far) return null;
        }
        return from.lerp(to, near);
    }

    // worldTrace(x,y,z,dx,dy,dz,shape,fluid,entities) returns a hit snapshot or nil and a miss reason.
    static Object[] trace(Lua l) {
        Vec3 from = vector(l, 1), to = endpoint(from, vector(l, 4));
        var shape = shape(str(l, 7));
        var fluid = fluid(str(l, 8));
        Entities entities;
        try { entities = Entities.valueOf(str(l, 9).toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Expected None, Pickable, Living or All"); }
        ClientLevel level = mc().level;
        if (level == null || mc().player == null) return of(null, "no_world");
        var context = new ClipContext(from, to, shape, fluid, mc().player);
        Hit best = BlockGetter.traverseBlocks(from, to, context, (ctx, pos) -> sample(level, ctx, pos), ctx -> null);
        if (entities != Entities.NONE) {
            double nearest = best == null ? Double.POSITIVE_INFINITY : from.distanceToSqr(best.point);
            var area = new AABB(from, best == null ? to : best.point).inflate(1);
            for (var e : level.getEntities(mc().player, area, entities::matches)) {
                var box = e.getBoundingBox();
                if (entities == Entities.PICKABLE) box = box.inflate(e.getPickRadius());
                var point = box.contains(from) ? from : box.clip(from, to).orElse(null);
                if (point == null || from.distanceToSqr(point) >= nearest) continue;
                nearest = from.distanceToSqr(point);
                best = new Hit("Entity", point, null, BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString(), null, e);
            }
        }
        return best == null ? of(null, "miss") : of(best.data(from));
    }
}
