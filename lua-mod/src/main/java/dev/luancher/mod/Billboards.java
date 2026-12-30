package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;

/**
 * BillboardService: ESP labels, boxes, health bars and tracers on entities, blocks and world points.
 * Drawn on the HUD every frame (in Lua UI pixels), visible through walls.
 */
final class Billboards {
    private Billboards() {}

    static final class Tag {
        final int id;
        final LuaScript owner;
        DrawingTarget entity;           // null for a fixed point
        double x, y, z;                // fixed point (block center or world point)
        boolean block;                 // fixed point is a block: box is the block
        String text = "";
        int color = 0xFFFFFF, bg = 0x000000;
        double bgT = 0.45, offsetY = 0.3, maxDistance = 256, textScale = 1;
        boolean box, health, distance = true, tracer, name, visible = true;

        // Only fixed points are retained. The per-frame entity snapshot must never outlive the draw call.
        private Visible fixed;
        private String prefix, caption;
        private long meters;

        String withDistance(String label, double distance) {
            long rounded = Math.round(distance);
            if (rounded != meters || !label.equals(prefix)) {
                meters = rounded;
                prefix = label;
                caption = (label.isEmpty() ? "" : label + "  ") + "\u00a77" + rounded + "m\u00a7r";
            }
            return caption;
        }

        Tag(int id, LuaScript owner) { this.id = id; this.owner = owner; }
    }

    static final Map<Integer, Tag> TAGS = new ConcurrentHashMap<>();
    private static int nextId = 1;

    static boolean owns(LuaScript s) {
        for (Tag t : TAGS.values()) if (t.owner == s) return true;
        return false;
    }

    static void releaseOwnedBy(LuaScript s) {
        TAGS.values().removeIf(t -> s == null || t.owner == s);
    }

    private static int color(double v) { return ((int) v) & 0xFFFFFF; }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("bbNew", (sc, l) -> {
            if (TAGS.size() >= 2000) throw new IllegalStateException("Too many billboards (limit 2000)");
            Tag t = new Tag(nextId++, sc);
            TAGS.put(t.id, t);
            return of((double) t.id);
        });
        n.put("bbSet", (sc, l) -> {
            Tag t = TAGS.get((int) l.toNumber(1));
            if (t == null || t.owner != sc) return NONE;
            String k = LuaApi.str(l, 2);
            if (k.equals("Point") || k.equals("Block") || k.equals("Entity") || k.equals("Offset")) t.fixed = null;
            switch (k) {
                case "Entity" -> t.entity = DrawingTarget.capture((int) l.toNumber(3));
                case "Point" -> { t.entity = null; t.block = false; t.x = l.toNumber(3); t.y = l.toNumber(4); t.z = l.toNumber(5); }
                case "Block" -> { t.entity = null; t.block = true; t.x = Math.floor(l.toNumber(3)) + 0.5; t.y = Math.floor(l.toNumber(4)); t.z = Math.floor(l.toNumber(5)) + 0.5; }
                case "Text" -> t.text = LuaApi.str(l, 3);
                case "Color" -> t.color = color(l.toNumber(3));
                case "Background" -> t.bg = color(l.toNumber(3));
                case "BackgroundTransparency" -> t.bgT = Math.max(0, Math.min(1, l.toNumber(3)));
                case "Offset" -> t.offsetY = l.toNumber(3);
                case "MaxDistance" -> t.maxDistance = l.toNumber(3);
                case "TextScale" -> t.textScale = Math.max(0.3, Math.min(4, l.toNumber(3)));
                case "Box" -> t.box = l.toBoolean(3);
                case "Health" -> t.health = l.toBoolean(3);
                case "Distance" -> t.distance = l.toBoolean(3);
                case "Tracer" -> t.tracer = l.toBoolean(3);
                case "Name" -> t.name = l.toBoolean(3);
                case "Visible" -> t.visible = l.toBoolean(3);
                default -> throw new IllegalArgumentException("Unknown billboard property: " + k);
            }
            return NONE;
        });
        n.put("bbRemove", (sc, l) -> {
            Tag t = TAGS.get((int) l.toNumber(1));
            if (t != null && t.owner == sc) TAGS.remove(t.id);
            return NONE;
        });
        n.put("bbClear", (sc, l) -> { releaseOwnedBy(sc); return NONE; });
        n.put("bbCount", (sc, l) -> of((double) TAGS.values().stream().filter(t -> t.owner == sc).count()));
    }

    private static final class Visible {
        final Tag tag;
        final Entity entity;
        final AABB bounds;
        final Vec3 point;
        double distance;

        Visible(Tag tag, Entity entity, AABB bounds, Vec3 point) {
            this.tag = tag;
            this.entity = entity;
            this.bounds = bounds;
            this.point = point;
        }
    }

    /** Snapshot the camera once for all labels and corners. Coordinates match CameraMods.worldToScreen. */
    static final class Projection {
        private final Vec3 origin;
        private final Matrix4f matrix;
        private final Vector4f clip = new Vector4f();
        private final double halfWidth, halfHeight;
        double x, y;

        Projection(net.minecraft.client.Camera camera, double[] viewport) {
            origin = camera.position();
            matrix = camera.getViewRotationProjectionMatrix(new Matrix4f());
            halfWidth = viewport[0] / 2;
            halfHeight = viewport[1] / 2;
        }

        boolean project(double wx, double wy, double wz) {
            matrix.transform(clip.set((float) (wx - origin.x), (float) (wy - origin.y), (float) (wz - origin.z), 1f));
            if (clip.w <= 0.0001f) return false;
            x = (1d + clip.x / clip.w) * halfWidth;
            y = (1d - clip.y / clip.w) * halfHeight;
            return true;
        }
    }

    /** Called from UiApi.draw with the pose already scaled to Lua UI pixels. */
    static void draw(GuiGraphicsExtractor g) {
        if (TAGS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 eye = mc.player.getEyePosition(pt);
        draw(g, mc, pt, eye);
    }

    static void draw(GuiGraphicsExtractor g, Minecraft mc, float pt, Vec3 eye) {
        double[] vp = UiApi.viewport();
        var camera = mc.gameRenderer.mainCamera();
        if (!camera.isInitialized()) return;
        var projection = new Projection(camera, vp);
        List<Visible> list = new ArrayList<>(TAGS.size());
        for (Tag t : TAGS.values()) {
            if (!t.visible) continue;
            Visible v;
            if (t.entity != null) {
                Entity e = t.entity.resolve(mc.level);
                if (e == null || e.isRemoved()) continue;
                Vec3 p = e.getPosition(pt);
                AABB box = e.getBoundingBox().move(p.subtract(e.position()));
                v = new Visible(t, e, box, new Vec3(p.x, box.maxY + t.offsetY, p.z));
            } else {
                if (t.fixed == null) {
                    var box = t.block ? new AABB(t.x - 0.5, t.y, t.z - 0.5, t.x + 0.5, t.y + 1, t.z + 0.5) : null;
                    t.fixed = new Visible(t, null, box, new Vec3(t.x, (t.block ? t.y + 1 : t.y) + t.offsetY, t.z));
                }
                v = t.fixed;
            }
            v.distance = v.point.distanceTo(eye);
            if (v.distance <= t.maxDistance) list.add(v);
        }
        // Interpolate each entity once and sort only visible labels by their actual anchor distance.
        list.sort((a, b) -> Double.compare(b.distance, a.distance));
        for (Visible visible : list) {
            Tag t = visible.tag;
            Entity e = visible.entity;
            AABB boxW = visible.bounds;
            Vec3 anchor = visible.point;
            if (t.box && boxW != null) {
                double[] r = project(boxW, projection);
                if (r != null) {
                    int x0 = (int) Math.round(r[0]), y0 = (int) Math.round(r[1]), x1 = (int) Math.round(r[2]), y1 = (int) Math.round(r[3]);
                    g.outline(x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2, 0x90000000);
                    g.outline(x0, y0, x1 - x0, y1 - y0, 0xFF000000 | t.color);
                    if (t.health && e instanceof LivingEntity le) {
                        double frac = Math.max(0, Math.min(1, le.getHealth() / Math.max(1, le.getMaxHealth())));
                        int hy = (int) Math.round(y1 - (y1 - y0) * frac);
                        g.fill(x0 - 4, y0, x0 - 2, y1, 0xA0000000);
                        g.fill(x0 - 4, hy, x0 - 2, y1, 0xFF000000 | healthColor(frac));
                    }
                }
            }
            if (!projection.project(anchor.x, anchor.y, anchor.z)
                || projection.x < -200 || projection.x > vp[0] + 200 || projection.y < -50 || projection.y > vp[1] + 50) continue;
            String label = t.text;
            if (t.name && e != null) label = label.isEmpty() ? e.getName().getString() : e.getName().getString() + " " + label;
            if (t.health && e instanceof LivingEntity le && !t.box)
                label = (label.isEmpty() ? "" : label + "  ") + String.format(java.util.Locale.ROOT, "§c%.1f❤§r", le.getHealth() + le.getAbsorptionAmount());
            if (t.distance) label = t.withDistance(label, visible.distance);
            if (label.isEmpty()) continue;
            var font = mc.font;
            float sc = (float) t.textScale;
            float w = Ui.widthF(font, label) + 6, h = 11;
            g.pose().pushMatrix();
            try {
                g.pose().translate((float) projection.x, (float) projection.y);
                g.pose().scale(sc, sc);
                int bx = Math.round(-w / 2), by = -Math.round(h);
                if (t.bgT < 1) {
                    int a = (int) Math.round((1 - t.bgT) * 255) << 24;
                    if (!Shapes.fill(g, bx, by, Math.round(w), h, 2.5, a | t.bg, a | t.bg, true)) g.fill(bx, by, bx + Math.round(w), by + (int) h, a | t.bg);
                }
                Ui.text(g, font, label, bx + 3, by + 2, 0xFF000000 | t.color, t.bgT >= 1);
            } finally { g.pose().popMatrix(); }
        }
    }

    /** Tracers are real 3D lines drawn with the frame's gizmos (Render3D), so they never lag behind. */
    static void drawTracers(Minecraft mc, float pt, Vec3 from) {
        for (Tag t : TAGS.values()) {
            if (!t.visible || !t.tracer) continue;
            Vec3 to;
            if (t.entity != null) {
                Entity e = t.entity.resolve(mc.level);
                if (e == null || e.isRemoved()) continue;
                to = Render3D.interpolatedBox(e, pt).getCenter();
            } else to = t.block ? new Vec3(t.x, t.y + 0.5, t.z) : new Vec3(t.x, t.y, t.z);
            if (to.distanceTo(from) > t.maxDistance) continue;
            net.minecraft.gizmos.Gizmos.line(from, to, 0xD0000000 | t.color, 1.5f).setAlwaysOnTop();
        }
    }

    private static int healthColor(double f) {
        int r = (int) Math.round(255 * Math.min(1, 2 * (1 - f))), gr = (int) Math.round(255 * Math.min(1, 2 * f));
        return (r << 16) | (gr << 8) | 0x30;
    }

    /** Screen rectangle of a world box (null when any corner is behind the camera). */
    private static double[] project(AABB b, Projection p) {
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            if (!p.project((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY,
                    (i & 4) == 0 ? b.minZ : b.maxZ)) return null;
            x0 = Math.min(x0, p.x); y0 = Math.min(y0, p.y); x1 = Math.max(x1, p.x); y1 = Math.max(y1, p.y);
        }
        return new double[]{x0, y0, x1, y1};
    }

    /** A 1-pixel line made of short fills. */
    static void line(GuiGraphicsExtractor g, double ax, double ay, double bx, double by, int color) {
        double dx = bx - ax, dy = by - ay;
        int steps = (int) Math.min(2000, Math.max(Math.abs(dx), Math.abs(dy)));
        if (steps <= 0) return;
        boolean horiz = Math.abs(dx) > Math.abs(dy);
        int seg = 4;
        for (int i = 0; i < steps; i += seg) {
            int j = Math.min(steps, i + seg);
            double x = ax + dx * i / steps, y = ay + dy * i / steps;
            double x2 = ax + dx * j / steps, y2 = ay + dy * j / steps;
            if (horiz) g.fill((int) Math.round(Math.min(x, x2)), (int) Math.round(y), (int) Math.round(Math.max(x, x2)) + 1, (int) Math.round(y) + 1, color);
            else g.fill((int) Math.round(x), (int) Math.round(Math.min(y, y2)), (int) Math.round(x) + 1, (int) Math.round(Math.max(y, y2)) + 1, color);
        }
    }
}
