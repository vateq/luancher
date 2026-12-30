package dev.luancher.mod;

import dev.luancher.mod.mixin.EntityAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entity.Hitbox: changes the entity's real bounding box on the client (EntityBoxMixin), so the crosshair,
 * attacks, F3+B and every other client check use it right away. The server keeps its own box.
 * Size and Offset change the box itself; Visible, Color, Transparency, Rotation and LineWidth only change how
 * Luancher draws it (a bounding box cannot turn, so Rotation is drawn only).
 */
public final class Hitboxes {
    private Hitboxes() {}

    /** Size: NaN = the entity's own size on that axis. Offset moves the box. */
    record Size(double x, double y, double z) {}
    record Offset(double x, double y, double z) {}
    static final class Style {
        int color = 0xFFD34D;
        double transparency = 1;   // fill: 1 = no fill, 0 = solid
        double rotation;           // degrees around Y (drawn only)
        float width = 1.5f;
    }

    static final Map<Integer, Size> SIZES = new ConcurrentHashMap<>();
    static final Map<Integer, Offset> OFFSETS = new ConcurrentHashMap<>();
    /** Entities whose hitbox is drawn by Luancher (color). F3+B shows the changed box as well. */
    static final Map<Integer, Integer> VISIBLE = new ConcurrentHashMap<>();
    static final Map<Integer, Style> STYLES = new ConcurrentHashMap<>();

    // Each property has a separate writer. A failed color change cannot undo someone else's size.
    private static final Map<Integer, Changes> changes = new java.util.HashMap<>();
    private static final class Changes {
        final LocalLayers<Size> sizes = new LocalLayers<>();
        final LocalLayers<Offset> offsets = new LocalLayers<>();
        final LocalLayers<Integer> visible = new LocalLayers<>(), color = new LocalLayers<>();
        final LocalLayers<Double> transparency = new LocalLayers<>(), rotation = new LocalLayers<>();
        final LocalLayers<Float> width = new LocalLayers<>();

        void publish(int id) {
            Size oldSize = SIZES.get(id);
            Offset oldOffset = OFFSETS.get(id);
            put(SIZES, id, sizes.get(null));
            put(OFFSETS, id, offsets.get(null));
            put(VISIBLE, id, visible.get(null));
            if (color.get(null) == null && rotation.get(null) == null && transparency.get(null) == null && width.get(null) == null)
                STYLES.remove(id);
            else {
                Style style = new Style();
                if (color.get(null) != null) style.color = color.get(null);
                if (transparency.get(null) != null) style.transparency = transparency.get(null);
                if (rotation.get(null) != null) style.rotation = rotation.get(null);
                if (width.get(null) != null) style.width = width.get(null);
                STYLES.put(id, style);
            }
            if (!java.util.Objects.equals(oldSize, SIZES.get(id)) || !java.util.Objects.equals(oldOffset, OFFSETS.get(id)))
                refresh(id);
        }

        boolean end(int id, LuaScript owner, boolean success) {
            boolean changed = false, keep = false;
            for (var field : java.util.List.of(sizes, offsets, visible, color, transparency, rotation, width)) {
                changed |= field.end(owner, success);
                keep |= field.hasPending() || field.get(null) != null;
            }
            if (changed) publish(id);
            return !keep;
        }
    }

    private static <T> void put(Map<Integer, T> map, int id, T value) {
        if (value == null) map.remove(id); else map.put(id, value);
    }

    static void end(LuaScript owner, boolean success) {
        changes.entrySet().removeIf(entry -> entry.getValue().end(entry.getKey(), owner, success));
    }

    private static Changes edit(int id) { return changes.computeIfAbsent(id, key -> new Changes()); }

    static void set(LuaScript owner, int id, double x, double y, double z) {
        var c = edit(id);
        c.sizes.put(owner, Double.isNaN(x) ? null : new Size(clamp(x), clamp(y), clamp(z)));
        c.publish(id);
    }

    static void offset(LuaScript owner, int id, double x, double y, double z) {
        var c = edit(id);
        c.offsets.put(owner, x == 0 && y == 0 && z == 0 ? null : new Offset(x, y, z));
        c.publish(id);
    }

    static void show(LuaScript owner, int id, int color) {
        var c = edit(id);
        c.visible.put(owner, color < 0 ? null : color);
        c.publish(id);
    }

    static void style(LuaScript owner, int id, String key, double value) {
        var c = edit(id);
        switch (key) {
            case "color" -> {
                c.color.put(owner, (int) value);
                if (VISIBLE.containsKey(id)) c.visible.put(owner, (int) value);
            }
            case "transparency" -> c.transparency.put(owner, Math.max(0, Math.min(1, value)));
            case "rotation" -> c.rotation.put(owner, value);
            case "width" -> c.width.put(owner, (float) Math.max(0.5, Math.min(10, value)));
            default -> throw new IllegalArgumentException("Hitbox: unknown style " + key);
        }
        c.publish(id);
    }

    static void reset(LuaScript owner, int id) {
        var c = changes.get(id);
        if (c == null) return;
        for (var field : java.util.List.of(c.sizes, c.offsets, c.visible, c.color, c.transparency, c.rotation, c.width))
            if (!field.empty()) field.put(owner, null);
        c.publish(id);
    }

    static boolean modified(int id) { return SIZES.containsKey(id) || OFFSETS.containsKey(id); }

    private static double clamp(double v) { return Math.max(0.05, Math.min(64, v)); }

    static void reset(int id) {
        changes.remove(id);
        boolean changed = SIZES.remove(id) != null;
        changed |= OFFSETS.remove(id) != null;
        if (changed) refresh(id);
        VISIBLE.remove(id);
        STYLES.remove(id);
    }

    static void resetAll() {
        changes.clear();
        var ids = new ArrayList<>(SIZES.keySet());
        ids.addAll(OFFSETS.keySet());
        SIZES.clear();
        OFFSETS.clear();
        VISIBLE.clear();
        STYLES.clear();
        ids.forEach(Hitboxes::refresh);
    }

    /** Rebuilds the entity's box now (otherwise it changes on its next move). */
    static void refresh(int id) {
        var level = Minecraft.getInstance().level;
        Entity e = level == null ? null : level.getEntity(id);
        if (e != null) e.setBoundingBox(((EntityAccessor) e).luancher$makeBoundingBox());
    }

    /** Called for every Entity.setBoundingBox: returns the changed box for entities with a custom size or offset. */
    public static AABB adjust(Entity e, AABB box) {
        if (SIZES.isEmpty() && OFFSETS.isEmpty()) return box;
        if (!e.level().isClientSide() || e instanceof LocalPlayer) return box;
        Size s = SIZES.get(e.getId());
        Offset o = OFFSETS.get(e.getId());
        if (s == null && o == null) return box;
        if (s != null) {
            double cx = (box.minX + box.maxX) / 2, cz = (box.minZ + box.maxZ) / 2;
            box = new AABB(cx - s.x() / 2, box.minY, cz - s.z() / 2, cx + s.x() / 2, box.minY + s.y(), cz + s.z() / 2);
        }
        if (o != null) box = box.move(o.x(), o.y(), o.z());
        return box;
    }

    /** Draws one visible hitbox: outline (turned by Rotation) and an optional fill. */
    static void draw(AABB b, int rgb) { draw(b, rgb, null); }

    static void draw(AABB b, int rgb, Style st) {
        int line = 0xFF000000 | (rgb & 0xFFFFFF);
        float width = st == null ? 1.5f : st.width;
        double rot = st == null ? 0 : st.rotation;
        double fillAlpha = st == null ? 0 : 1 - Math.max(0, Math.min(1, st.transparency));
        if (rot == 0) {
            GizmoStyle style = fillAlpha > 0.003
                ? GizmoStyle.strokeAndFill(line, width, ((int) Math.round(fillAlpha * 255) << 24) | (rgb & 0xFFFFFF))
                : GizmoStyle.stroke(line, width);
            Gizmos.cuboid(b, style).setAlwaysOnTop();
            return;
        }
        double cx = (b.minX + b.maxX) / 2, cz = (b.minZ + b.maxZ) / 2, hx = b.getXsize() / 2, hz = b.getZsize() / 2;
        double r = Math.toRadians(rot), cos = Math.cos(r), sin = Math.sin(r);
        Vec3[] lo = new Vec3[4], hi = new Vec3[4];
        double[][] c = { { -hx, -hz }, { hx, -hz }, { hx, hz }, { -hx, hz } };
        for (int i = 0; i < 4; i++) {
            double x = cx + c[i][0] * cos - c[i][1] * sin, z = cz + c[i][0] * sin + c[i][1] * cos;
            lo[i] = new Vec3(x, b.minY, z);
            hi[i] = new Vec3(x, b.maxY, z);
        }
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            Gizmos.line(lo[i], lo[j], line, width).setAlwaysOnTop();
            Gizmos.line(hi[i], hi[j], line, width).setAlwaysOnTop();
            Gizmos.line(lo[i], hi[i], line, width).setAlwaysOnTop();
        }
        if (fillAlpha > 0.003) {
            GizmoStyle fill = GizmoStyle.fill(((int) Math.round(fillAlpha * 255) << 24) | (rgb & 0xFFFFFF));
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                Gizmos.rect(lo[i], lo[j], hi[j], hi[i], fill);
            }
            Gizmos.rect(hi[0], hi[1], hi[2], hi[3], fill);
            Gizmos.rect(lo[0], lo[1], lo[2], lo[3], fill);
        }
    }
}
