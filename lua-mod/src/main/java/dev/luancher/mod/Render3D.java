package dev.luancher.mod;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;

/**
 * RenderService.DrawLine / DrawBox: 3D lines and boxes drawn in the world every frame (not every tick), with
 * entity positions interpolated to the frame, so tracers and boxes follow moving things without lag.
 */
final class Render3D {
    private Render3D() {}

    /** One end of a line, or the target of a box. */
    static final class Anchor {
        DrawingTarget target;
        String type = "point";       // point, entity, block, camera
        double x, y, z;              // point / block position; entity: x = id, y = height fraction (0 feet, 0.5 center, 1 top)
    }

    static final class Shape {
        final int id;
        final LuaScript owner;
        final boolean box;
        final Anchor a = new Anchor(), b = new Anchor();
        int color = 0xFFFFFF;
        double transparency = 0, fillTransparency = 1;
        float thickness = 2;
        boolean visible = true, onTop = true;
        double sx = 1, sy = 1, sz = 1, maxDistance = 512;

        Shape(int id, LuaScript owner, boolean box) { this.id = id; this.owner = owner; this.box = box; }
    }

    static final Map<Integer, Shape> SHAPES = new ConcurrentHashMap<>();
    private static int nextId = 1;

    static boolean owns(LuaScript s) {
        for (Shape sh : SHAPES.values()) if (sh.owner == s) return true;
        return false;
    }

    static void releaseOwnedBy(LuaScript s) { SHAPES.values().removeIf(sh -> s == null || sh.owner == s); }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("r3New", (sc, l) -> {
            if (SHAPES.size() >= 4000) throw new IllegalStateException("Too many drawings (limit 4000)");
            Shape s = new Shape(nextId++, sc, LuaApi.str(l, 1).equals("box"));
            SHAPES.put(s.id, s);
            return of((double) s.id);
        });
        // r3Anchor(id, 1 or 2, type, x, y, z)
        n.put("r3Anchor", (sc, l) -> {
            Shape s = get(sc, l);
            Anchor a = l.toNumber(2) == 2 ? s.b : s.a;
            a.type = LuaApi.str(l, 3);
            a.x = l.isNoneOrNil(4) ? 0 : l.toNumber(4);
            a.target = a.type.equals("entity") ? DrawingTarget.capture((int) a.x) : null;
            a.y = l.isNoneOrNil(5) ? 0 : l.toNumber(5);
            a.z = l.isNoneOrNil(6) ? 0 : l.toNumber(6);
            return NONE;
        });
        n.put("r3Set", (sc, l) -> {
            Shape s = get(sc, l);
            String k = LuaApi.str(l, 2);
            switch (k) {
                case "Color" -> s.color = ((int) l.toNumber(3)) & 0xFFFFFF;
                case "Transparency" -> s.transparency = clamp01(l.toNumber(3));
                case "FillTransparency" -> s.fillTransparency = clamp01(l.toNumber(3));
                case "Thickness" -> s.thickness = (float) Math.max(0.5, Math.min(10, l.toNumber(3)));
                case "Visible" -> s.visible = l.toBoolean(3);
                case "AlwaysOnTop" -> s.onTop = l.toBoolean(3);
                case "MaxDistance" -> s.maxDistance = l.toNumber(3);
                case "Size" -> { s.sx = l.toNumber(3); s.sy = l.toNumber(4); s.sz = l.toNumber(5); }
                default -> throw new IllegalArgumentException("Unknown drawing property: " + k);
            }
            return NONE;
        });
        n.put("r3Remove", (sc, l) -> {
            Shape s = SHAPES.get((int) l.toNumber(1));
            if (s != null && s.owner == sc) SHAPES.remove(s.id);
            return NONE;
        });
        n.put("r3Clear", (sc, l) -> { releaseOwnedBy(sc); return NONE; });
        n.put("r3Count", (sc, l) -> of((double) SHAPES.values().stream().filter(s -> s.owner == sc).count()));
    }

    private static Shape get(LuaScript sc, party.iroiro.luajava.Lua l) {
        Shape s = SHAPES.get((int) l.toNumber(1));
        if (s == null || s.owner != sc) throw new IllegalArgumentException("This drawing was removed");
        return s;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    static int argb(int rgb, double transparency) {
        return ((int) Math.round((1 - transparency) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    /** Where an anchor is in this frame, or null when its entity is gone. */
    private static Vec3 resolve(Minecraft mc, Anchor a, float pt, Vec3 eye) {
        return switch (a.type) {
            case "entity" -> {
                Entity e = a.target.resolve(mc.level);
                if (e == null || e.isRemoved()) yield null;
                AABB box = interpolatedBox(e, pt);
                yield new Vec3((box.minX + box.maxX) / 2, box.minY + (box.maxY - box.minY) * a.y, (box.minZ + box.maxZ) / 2);
            }
            case "block" -> new Vec3(Math.floor(a.x) + 0.5, Math.floor(a.y) + 0.5, Math.floor(a.z) + 0.5);
            case "camera" -> eye;
            default -> new Vec3(a.x, a.y, a.z);
        };
    }

    static AABB interpolatedBox(Entity e, float pt) {
        AABB current = e.getBoundingBox();
        if (e.xo == e.getX() && e.yo == e.getY() && e.zo == e.getZ()) return current;
        Vec3 pos = e.getPosition(pt);
        return current.move(pos.x - e.getX(), pos.y - e.getY(), pos.z - e.getZ());
    }

    /** Called once per frame while the world's gizmos are collected (LevelRendererMixin). */
    static void drawFrame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Camera cam = mc.gameRenderer.mainCamera();
        Vec3 camPos = cam.position();
        var f = cam.forwardVector();
        // Tracers start just in front of the camera: a line from the eye itself would be a single point.
        Vec3 eye = camPos.add(f.x() * 0.6, f.y() * 0.6, f.z() * 0.6);
        WorldEdits.drawGizmos(pt);
        for (Shape s : SHAPES.values()) {
            if (!s.visible) continue;
            if (s.box) {
                drawBox(mc, s, pt, camPos);
                continue;
            }
            Vec3 p1 = resolve(mc, s.a, pt, eye), p2 = resolve(mc, s.b, pt, eye);
            if (p1 == null || p2 == null) continue;
            if (p2.distanceTo(camPos) > s.maxDistance && p1.distanceTo(camPos) > s.maxDistance) continue;
            var g = Gizmos.line(p1, p2, argb(s.color, s.transparency), s.thickness);
            if (s.onTop) g.setAlwaysOnTop();
        }
        Billboards.drawTracers(mc, pt, eye);
    }

    private static void drawBox(Minecraft mc, Shape s, float pt, Vec3 camPos) {
        AABB box;
        switch (s.a.type) {
            case "entity" -> {
                Entity e = s.a.target.resolve(mc.level);
                if (e == null || e.isRemoved()) return;
                box = interpolatedBox(e, pt);
            }
            case "block" -> {
                double x = Math.floor(s.a.x), y = Math.floor(s.a.y), z = Math.floor(s.a.z);
                box = new AABB(x, y, z, x + 1, y + 1, z + 1);
            }
            default -> box = new AABB(s.a.x - s.sx / 2, s.a.y, s.a.z - s.sz / 2, s.a.x + s.sx / 2, s.a.y + s.sy, s.a.z + s.sz / 2);
        }
        if (box.getCenter().distanceTo(camPos) > s.maxDistance) return;
        int stroke = argb(s.color, s.transparency);
        GizmoStyle style = s.fillTransparency < 1
            ? GizmoStyle.strokeAndFill(stroke, s.thickness, argb(s.color, s.fillTransparency))
            : GizmoStyle.stroke(stroke, s.thickness);
        var g = Gizmos.cuboid(box, style);
        if (s.onTop) g.setAlwaysOnTop();
    }
}
