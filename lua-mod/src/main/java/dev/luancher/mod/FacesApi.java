package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;

/**
 * Block.Faces / Entity.Faces: the 6 sides of a block's shape or an entity's box, each with whether you can see it
 * from your eyes (rays to points spread on the face, blocks in the way count), whether it faces you, whether it is
 * on screen and in reach, and the best point to aim at. Read only: nothing is sent.
 */
public final class FacesApi {
    private FacesApi() {}

    private static final Direction[] ORDER = {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    /** Sample points on a face, as fractions of its size from the center (the center first). */
    private static final double[][] SAMPLES = {
        {0, 0}, {-0.3, -0.3}, {0.3, -0.3}, {-0.3, 0.3}, {0.3, 0.3}, {0, -0.42}, {0, 0.42}, {-0.42, 0}, {0.42, 0}};

    private static String faceName(Direction d) {
        return switch (d) {
            case UP -> "Top"; case DOWN -> "Bottom"; case NORTH -> "North"; case SOUTH -> "South"; case EAST -> "East"; default -> "West";
        };
    }

    private static Map<String, Object> vec(Vec3 v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("X", v.x); m.put("Y", v.y); m.put("Z", v.z);
        return m;
    }

    /** The two directions along a face (u, v) for the sample points. */
    private static Vec3[] axes(Direction d) {
        return switch (d.getAxis()) {
            case Y -> new Vec3[]{new Vec3(1, 0, 0), new Vec3(0, 0, 1)};
            case Z -> new Vec3[]{new Vec3(1, 0, 0), new Vec3(0, 1, 0)};
            default -> new Vec3[]{new Vec3(0, 0, 1), new Vec3(0, 1, 0)};
        };
    }

    private static double span(AABB b, Vec3 axis) {
        return axis.x != 0 ? b.getXsize() : axis.y != 0 ? b.getYsize() : b.getZsize();
    }

    private interface Seen { boolean test(Vec3 eye, Vec3 point, Direction face); }

    private static List<Object> faces(AABB box, Seen seen, BlockPos block, double reach) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) throw new IllegalStateException("The player is not in a world");
        ClientLevel level = mc.level;
        Vec3 eye = p.getEyePosition();
        Vec3 c = box.getCenter();
        List<Object> out = new ArrayList<>();
        for (Direction d : ORDER) {
            Vec3 n = new Vec3(d.getStepX(), d.getStepY(), d.getStepZ());
            double half = d.getAxis() == Direction.Axis.X ? box.getXsize() / 2 : d.getAxis() == Direction.Axis.Y ? box.getYsize() / 2 : box.getZsize() / 2;
            Vec3 center = c.add(n.scale(half));
            Vec3[] uv = axes(d);
            double su = span(box, uv[0]), sv = span(box, uv[1]);

            boolean facing = n.dot(eye.subtract(center)) > 1e-6;
            boolean exposed = true;
            if (block != null) {
                BlockPos np = block.relative(d);
                BlockState ns = level.getBlockState(np);
                boolean flush = d.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? Math.abs(center.get(d.getAxis()) - (block.get(d.getAxis()) + 1)) < 1e-4
                    : Math.abs(center.get(d.getAxis()) - block.get(d.getAxis())) < 1e-4;
                exposed = !(flush && ns.canOcclude() && ns.isFaceSturdy(level, np, d.getOpposite()));
            }

            int visible = 0;
            Vec3 aim = null;
            double aimDist = Double.MAX_VALUE;
            if (facing) {
                for (double[] s : SAMPLES) {
                    Vec3 pt = center.add(uv[0].scale(s[0] * su)).add(uv[1].scale(s[1] * sv));
                    if (seen.test(eye, pt, d)) {
                        visible++;
                        if (aim == null) { aim = pt; aimDist = eye.distanceTo(pt); }
                    }
                }
            }
            double amount = (double) visible / SAMPLES.length;
            Vec3 target = aim != null ? aim : center;
            double[] scr = CameraMods.worldToScreen(target.x, target.y, target.z);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("Name", faceName(d));
            m.put("Direction", d.getSerializedName());
            m.put("Normal", vec(n));
            m.put("Center", vec(center));
            m.put("AimPoint", vec(target));
            Vec3 size = new Vec3(d.getAxis() == Direction.Axis.X ? 0 : box.getXsize(),
                d.getAxis() == Direction.Axis.Y ? 0 : box.getYsize(), d.getAxis() == Direction.Axis.Z ? 0 : box.getZsize());
            m.put("Size", vec(size));
            m.put("Area", su * sv);
            m.put("IsFacingYou", facing);
            m.put("IsExposed", exposed);
            m.put("IsVisible", visible > 0);
            m.put("VisibleAmount", amount);
            m.put("IsOnScreen", scr != null && scr[2] > 0);
            if (scr != null) { m.put("ScreenX", scr[0]); m.put("ScreenY", scr[1]); }
            double dist = eye.distanceTo(target);
            m.put("Distance", dist);
            m.put("InReach", (aim != null ? aimDist : dist) <= reach);
            out.add(m);
        }
        return out;
    }

    static void register(Map<String, LuaApi.Native> n) {
        // blockFaces(x, y, z): the 6 faces of the block's outline shape (a full cube for an empty shape)
        n.put("blockFaces", (sc, l) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) throw new IllegalStateException("The player is not in a world");
            BlockPos pos = BlockPos.containing(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            BlockState st = mc.level.getBlockState(pos);
            VoxelShape shape = st.getShape(mc.level, pos, CollisionContext.of(mc.player));
            AABB box = shape.isEmpty() ? new AABB(pos) : shape.bounds().move(pos);
            LocalPlayer p = mc.player;
            Seen seen = (eye, pt, face) -> {
                // a ray a little past the point: it must hit this block, on this face
                Vec3 dir = pt.subtract(eye).normalize();
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, pt.add(dir.scale(0.05)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) && hit.getDirection() == face;
            };
            return of(faces(box, seen, pos, p.blockInteractionRange()));
        });
        // entityFaces(id): the 6 faces of the entity's box; blocks in the way hide it
        n.put("entityFaces", (sc, l) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) throw new IllegalStateException("The player is not in a world");
            Entity e = mc.level.getEntity((int) l.toNumber(1));
            if (e == null) return NIL;
            LocalPlayer p = mc.player;
            Seen seen = (eye, pt, face) -> {
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, pt, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(eye) >= pt.distanceToSqr(eye) - 1e-4;
            };
            return of(faces(e.getBoundingBox(), seen, null, p.entityInteractionRange()));
        });
    }
}
