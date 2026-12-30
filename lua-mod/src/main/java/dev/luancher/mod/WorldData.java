package dev.luancher.mod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.*;

/** On-demand client snapshots. Missing terrain is different from air and never triggers a chunk load. */
final class WorldData {
    private WorldData() {}

    static int coordinate(double value) {
        if (!Double.isFinite(value) || value < -30_000_000 || value >= 30_000_000)
            throw new IllegalArgumentException("Expected a finite block coordinate in [-30000000, 30000000)");
        return (int) Math.floor(value);
    }

    private static int coordinate(Lua l, int i) {
        if (!l.isNumber(i)) throw new IllegalArgumentException("Missing block coordinate #" + i);
        return coordinate(l.toNumber(i));
    }

    static BlockPos position(Lua l) {
        return new BlockPos(coordinate(l, 1), coordinate(l, 2), coordinate(l, 3));
    }

    static LevelChunk chunk(ClientLevel level, int x, int z) {
        // ClientLevel.hasChunk always returns true in 26.3. The last argument prevents a dummy chunk.
        return level == null ? null : level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
    }

    static boolean available(ClientLevel level, BlockPos pos) {
        return level != null && level.isInsideBuildHeight(pos) && chunk(level, pos.getX(), pos.getZ()) != null;
    }

    private static boolean neighborhood(ClientLevel level, BlockPos pos, int radius) {
        if (!available(level, pos)) return false;
        int x = pos.getX(), z = pos.getZ();
        // Fluid flow and indirect power sample neighbors. Do not invent air across a chunk boundary.
        for (int cx = (x - radius) >> 4; cx <= ((x + radius) >> 4); cx++) {
            for (int cz = (z - radius) >> 4; cz <= ((z + radius) >> 4); cz++) {
                if ((cx != (x >> 4) || cz != (z >> 4)) && chunk(level, cx << 4, cz << 4) == null) return false;
            }
        }
        return true;
    }

    private static Object[] column(ClientLevel level, int x, int z) {
        LevelChunk chunk = chunk(level, x, z);
        if (chunk == null) return NIL;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ChunkX", x >> 4);
        out.put("ChunkZ", z >> 4);
        height(out, chunk, Heightmap.Types.WORLD_SURFACE, "SurfaceY", x, z);
        height(out, chunk, Heightmap.Types.MOTION_BLOCKING, "MotionY", x, z);
        height(out, chunk, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, "MotionNoLeavesY", x, z);
        return of(out);
    }

    private static void height(Map<String, Object> out, LevelChunk chunk, Heightmap.Types type, String key, int x, int z) {
        // getHeight would generate a missing map for the entire chunk. Only read the ones sent by the server.
        if (!chunk.hasPrimedHeightmap(type)) return;
        int y = chunk.getHeight(type, x & 15, z & 15);
        if (y >= chunk.getMinY()) out.put(key, y);
    }

    private static Object[] bounds(ClientLevel level) {
        if (level == null) return NIL;
        var dimension = level.dimensionType();
        var border = level.getWorldBorder();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("Dimension", level.dimension().identifier().toString());
        out.put("MinY", level.getMinY());
        out.put("MaxY", level.getMaxY());
        out.put("SeaLevel", level.getSeaLevel());
        out.put("LogicalHeight", dimension.logicalHeight());
        out.put("CoordinateScale", dimension.coordinateScale());
        out.put("HasSkyLight", dimension.hasSkyLight());
        out.put("HasCeiling", dimension.hasCeiling());
        out.put("HasFixedTime", dimension.hasFixedTime());
        out.put("AmbientLight", dimension.ambientLight());
        out.put("Border", Map.of(
            "MinX", border.getMinX(), "MaxX", border.getMaxX(), "MinZ", border.getMinZ(), "MaxZ", border.getMaxZ(),
            "CenterX", border.getCenterX(), "CenterZ", border.getCenterZ(), "Size", border.getSize(),
            "TargetSize", border.getLerpTarget(), "Status", border.getStatus().name(), "WarningBlocks", border.getWarningBlocks()));
        return of(out);
    }

    static List<Object> boxes(VoxelShape shape, BlockPos pos) {
        var out = new ArrayList<>();
        appendBoxes(shape, pos, null, out);
        return out;
    }

    private static void appendBoxes(VoxelShape shape, BlockPos pos, AABB area, List<Object> out) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        shape.forAllBoxes((x0, y0, z0, x1, y1, z1) -> {
            if (area != null && !area.intersects(x + x0, y + y0, z + z0, x + x1, y + y1, z + z1)) return;
            if (out.size() >= 512) throw new IllegalArgumentException("Query exceeds 512 boxes. Use a smaller area");
            out.add(Map.of("MinX", x + x0, "MinY", y + y0, "MinZ", z + z0,
                           "MaxX", x + x1, "MaxY", y + y1, "MaxZ", z + z1));
        });
    }

    static AABB area(double x0, double y0, double z0, double x1, double y1, double z1) {
        coordinate(x0); coordinate(y0); coordinate(z0);
        coordinate(x1); coordinate(y1); coordinate(z1);
        if (!(x0 < x1 && y0 < y1 && z0 < z1 && x1 - x0 <= 8 && y1 - y0 <= 8 && z1 - z0 <= 8))
            throw new IllegalArgumentException("Expected min < max with each box side at most 8 blocks");
        return new AABB(x0, y0, z0, x1, y1, z1);
    }

    static AABB sweep(AABB box, Direction.Axis axis, double distance) {
        if (!Double.isFinite(distance) || Math.abs(distance) > 16)
            throw new IllegalArgumentException("Expected a signed distance of at most 16 blocks");
        return switch (axis) {
            case X -> box.expandTowards(distance, 0, 0);
            case Y -> box.expandTowards(0, distance, 0);
            case Z -> box.expandTowards(0, 0, distance);
        };
    }

    private static Object[] collisions(Lua l, boolean clip) {
        for (int i = 1; i <= 6; i++)
            if (!l.isNumber(i)) throw new IllegalArgumentException("Expected numeric minimum and maximum corners");
        AABB box = area(l.toNumber(1), l.toNumber(2), l.toNumber(3), l.toNumber(4), l.toNumber(5), l.toNumber(6));
        Direction.Axis axis = null;
        double distance = 0;
        AABB region = box;
        if (clip) {
            try { axis = Direction.Axis.valueOf(str(l, 7).toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Expected axis X, Y or Z"); }
            if (!l.isNumber(8)) throw new IllegalArgumentException("Expected a signed distance");
            distance = l.toNumber(8);
            region = sweep(box, axis, distance);
        }
        var level = mc().level;
        if (level == null || mc().player == null) return of(null, "no_world");
        // The collision iterator can inspect one extra cell for shapes such as fences and moving pistons.
        int lastX = coordinate(region.maxX + 1.0000001) >> 4;
        int lastZ = coordinate(region.maxZ + 1.0000001) >> 4;
        for (int x = coordinate(region.minX - 1.0000001) >> 4; x <= lastX; x++)
            for (int z = coordinate(region.minZ - 1.0000001) >> 4; z <= lastZ; z++)
                if (chunk(level, x << 4, z << 4) == null) return of(null, "unloaded");
        var shapes = level.getBlockCollisions(mc().player, region);
        if (clip) return of(Shapes.collide(axis, box, shapes, distance));
        var out = new ArrayList<>();
        for (var shape : shapes) appendBoxes(shape, BlockPos.ZERO, box, out);
        return of(out);
    }

    private static Object[] shape(ClientLevel level, BlockPos pos, String kind) {
        if (!available(level, pos)) return NIL;
        var state = level.getBlockState(pos);
        var context = mc().player == null ? CollisionContext.empty() : CollisionContext.of(mc().player);
        VoxelShape shape = switch (kind.toLowerCase(Locale.ROOT)) {
            case "collision" -> state.getCollisionShape(level, pos, context);
            case "outline" -> state.getShape(level, pos, context);
            case "support" -> state.getBlockSupportShape(level, pos);
            case "visual" -> state.getVisualShape(level, pos, context);
            case "interaction" -> state.getInteractionShape(level, pos);
            case "fluid" -> state.getFluidState().getShape(level, pos);
            default -> throw new IllegalArgumentException("Expected Collision, Outline, Support, Visual, Interaction or Fluid");
        };
        return of(boxes(shape, pos));
    }

    private static Object[] fluid(ClientLevel level, BlockPos pos) {
        if (!available(level, pos)) return NIL;
        var state = level.getFluidState(pos);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("Id", BuiltInRegistries.FLUID.getKey(state.getType()).toString());
        out.put("Empty", state.isEmpty());
        out.put("Source", state.isSource());
        out.put("Amount", state.getAmount());
        out.put("Height", state.getHeight(level, pos));
        if (neighborhood(level, pos, 1)) {
            var flow = state.getFlow(level, pos);
            out.put("FlowX", flow.x);
            out.put("FlowY", flow.y);
            out.put("FlowZ", flow.z);
        }
        return of(out);
    }

    private static Object[] power(ClientLevel level, BlockPos pos) {
        if (!neighborhood(level, pos, 2)) return NIL;
        Map<String, Object> out = new LinkedHashMap<>();
        for (Direction side : Direction.values()) {
            var neighbor = pos.relative(side);
            out.put(side.getSerializedName(), Map.of("Signal", level.getSignal(neighbor, side),
                "Direct", level.getDirectSignal(neighbor, side)));
        }
        return of(out);
    }

    static UUID uuid(String text) {
        if (text.length() == 36) {
            UUID id = UUID.fromString(text);
            if (id.toString().equalsIgnoreCase(text)) return id;
        }
        throw new IllegalArgumentException("Expected an entity UUID in 8-4-4-4-12 format");
    }

    static void register(Map<String, LuaApi.Native> n) {
        // worldCollisions(minX, minY, minZ, maxX, maxY, maxZ) returns overlapping solid block boxes, or nil and a reason.
        n.put("worldCollisions", (sc, l) -> collisions(l, false));
        // worldClipAxis(minX, minY, minZ, maxX, maxY, maxZ, axis, distance) returns signed travel allowed by blocks.
        n.put("worldClipAxis", (sc, l) -> collisions(l, true));
        // worldTrace(originXYZ, directionXYZ, shape, fluid, entities) returns a hit or nil and a miss reason.
        n.put("worldTrace", (sc, l) -> WorldTrace.trace(l));
        // worldChunkLoaded(x, z) checks the chunk at block coordinates, returning false outside a world.
        n.put("worldChunkLoaded", (sc, l) -> of(chunk(mc().level, coordinate(l, 1), coordinate(l, 2)) != null));
        // worldColumn(x, z) returns the top block Y for each available client heightmap, or nil if unloaded.
        n.put("worldColumn", (sc, l) -> column(mc().level, coordinate(l, 1), coordinate(l, 2)));
        // worldBounds() returns inclusive build heights, dimension properties and current border, or nil.
        n.put("worldBounds", (sc, l) -> bounds(mc().level));
        // blockBoxes(x, y, z, kind?) returns all shape boxes in world coordinates, or nil if unavailable.
        n.put("blockBoxes", (sc, l) -> shape(mc().level, position(l), l.isNoneOrNil(4) ? "Collision" : str(l, 4)));
        // blockFluid(x, y, z) returns fluid data, including flow when neighbors are available, or nil.
        n.put("blockFluid", (sc, l) -> fluid(mc().level, position(l)));
        // blockSignals(x, y, z) returns incoming redstone by neighbor direction, or nil for incomplete terrain.
        n.put("blockSignals", (sc, l) -> power(mc().level, position(l)));
        // entityByUUID(uuid) resolves a loaded entity in the active level or returns nil.
        n.put("entityByUUID", (sc, l) -> {
            UUID id = uuid(str(l, 1));
            var level = mc().level;
            var entity = level == null ? null : level.getEntity(id);
            if (entity == null || entity.isRemoved() || mc().player == null) return NIL;
            return of(ServicesApi.entityMap(entity, mc().player));
        });
    }
}
