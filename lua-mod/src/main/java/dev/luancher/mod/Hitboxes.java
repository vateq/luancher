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

    static void set(int id, double x, double y, double z) {
        if (Double.isNaN(x)) { if (SIZES.remove(id) != null) refresh(id); return; }   // ResetSize
        SIZES.put(id, new Size(clamp(x), clamp(y), clamp(z)));
        refresh(id);
    }

    static void offset(int id, double x, double y, double z) {
        if (x == 0 && y == 0 && z == 0) OFFSETS.remove(id); else OFFSETS.put(id, new Offset(x, y, z));
        refresh(id);
    }

    static Style style(int id) { return STYLES.computeIfAbsent(id, k -> new Style()); }

    static boolean modified(int id) { return SIZES.containsKey(id) || OFFSETS.containsKey(id); }

    private static double clamp(double v) { return Math.max(0.05, Math.min(64, v)); }

    static void reset(int id) {
        boolean changed = SIZES.remove(id) != null;
        changed |= OFFSETS.remove(id) != null;
        if (changed) refresh(id);
        VISIBLE.remove(id);
        STYLES.remove(id);
    }

    static void resetAll() {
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
