package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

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
        int entity = -1;               // entity id, or -1 for a fixed point
        double x, y, z;                // fixed point (block center or world point)
        boolean block;                 // fixed point is a block: box is the block
        String text = "";
        int color = 0xFFFFFF, bg = 0x000000;
        double bgT = 0.45, offsetY = 0.3, maxDistance = 256, textScale = 1;
        boolean box, health, distance = true, tracer, name, visible = true;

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
            if (TAGS.size() > 2000) throw new IllegalStateException("Too many billboards (limit 2000)");
            Tag t = new Tag(nextId++, sc);
            TAGS.put(t.id, t);
            return of((double) t.id);
        });
        n.put("bbSet", (sc, l) -> {
            Tag t = TAGS.get((int) l.toNumber(1));
            if (t == null || t.owner != sc) return NONE;
            String k = LuaApi.str(l, 2);
            switch (k) {
                case "Entity" -> t.entity = (int) l.toNumber(3);
                case "Point" -> { t.entity = -1; t.block = false; t.x = l.toNumber(3); t.y = l.toNumber(4); t.z = l.toNumber(5); }
                case "Block" -> { t.entity = -1; t.block = true; t.x = Math.floor(l.toNumber(3)) + 0.5; t.y = Math.floor(l.toNumber(4)); t.z = Math.floor(l.toNumber(5)) + 0.5; }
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

    /** Called from UiApi.draw with the pose already scaled to Lua UI pixels. */
    static void draw(GuiGraphicsExtractor g) {
        if (TAGS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 eye = mc.player.getEyePosition(pt);
        double[] vp = UiApi.viewport();
        List<Tag> list = new ArrayList<>(TAGS.values());
        // far tags first, so near labels are drawn on top
        list.sort((a, b) -> Double.compare(dist2(mc, b, pt, eye), dist2(mc, a, pt, eye)));
        for (Tag t : list) {
            if (!t.visible) continue;
            Entity e = null;
            AABB boxW;
            Vec3 anchor;
            if (t.entity >= 0) {
                e = mc.level.getEntity(t.entity);
                if (e == null || e.isRemoved()) continue;
                Vec3 p = e.getPosition(pt);
                AABB bb = e.getBoundingBox();
                boxW = bb.move(p.subtract(e.position()));
                anchor = new Vec3(p.x, boxW.maxY + t.offsetY, p.z);
            } else {
                boxW = t.block ? new AABB(t.x - 0.5, t.y, t.z - 0.5, t.x + 0.5, t.y + 1, t.z + 0.5) : null;
                anchor = new Vec3(t.x, (t.block ? t.y + 1 : t.y) + t.offsetY, t.z);
            }
            double dist = anchor.distanceTo(eye);
            if (dist > t.maxDistance) continue;

            if (t.box && boxW != null) {
                double[] r = project(boxW);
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
            String label = t.text;
            if (t.name && e != null) label = label.isEmpty() ? e.getName().getString() : e.getName().getString() + " " + label;
            if (t.health && e instanceof LivingEntity le && !t.box)
                label = (label.isEmpty() ? "" : label + "  ") + String.format(java.util.Locale.ROOT, "§c%.1f❤§r", le.getHealth() + le.getAbsorptionAmount());
            if (t.distance) label = (label.isEmpty() ? "" : label + "  ") + "§7" + Math.round(dist) + "m§r";
            if (label.isEmpty()) continue;
            double[] s = CameraMods.worldToScreen(anchor.x, anchor.y, anchor.z);
            if (s == null || s[0] < -200 || s[0] > vp[0] + 200 || s[1] < -50 || s[1] > vp[1] + 50) continue;
            var font = mc.font;
            float sc = (float) t.textScale;
            float w = Ui.widthF(font, label) + 6, h = 11;
            g.pose().pushMatrix();
            g.pose().translate((float) s[0], (float) s[1]);
            g.pose().scale(sc, sc);
            int bx = Math.round(-w / 2), by = -Math.round(h);
            if (t.bgT < 1) {
                int a = (int) Math.round((1 - t.bgT) * 255) << 24;
                if (!Shapes.fill(g, bx, by, Math.round(w), h, 2.5, a | t.bg, a | t.bg, true)) g.fill(bx, by, bx + Math.round(w), by + (int) h, a | t.bg);
            }
            Ui.text(g, font, label, bx + 3, by + 2, 0xFF000000 | t.color, t.bgT >= 1);
            g.pose().popMatrix();
        }
    }

    /** Tracers are real 3D lines drawn with the frame's gizmos (Render3D), so they never lag behind. */
    static void drawTracers(Minecraft mc, float pt, Vec3 from) {
        for (Tag t : TAGS.values()) {
            if (!t.visible || !t.tracer) continue;
            Vec3 to;
            if (t.entity >= 0) {
                Entity e = mc.level.getEntity(t.entity);
                if (e == null || e.isRemoved()) continue;
                to = Render3D.interpolatedBox(e, pt).getCenter();
            } else to = t.block ? new Vec3(t.x, t.y + 0.5, t.z) : new Vec3(t.x, t.y, t.z);
            if (to.distanceTo(from) > t.maxDistance) continue;
            net.minecraft.gizmos.Gizmos.line(from, to, 0xD0000000 | t.color, 1.5f).setAlwaysOnTop();
        }
    }

    private static double dist2(Minecraft mc, Tag t, float pt, Vec3 eye) {
        if (t.entity >= 0) {
            Entity e = mc.level.getEntity(t.entity);
            return e == null ? 0 : e.getPosition(pt).distanceToSqr(eye);
        }
        return new Vec3(t.x, t.y, t.z).distanceToSqr(eye);
    }

    private static int healthColor(double f) {
        int r = (int) Math.round(255 * Math.min(1, 2 * (1 - f))), gr = (int) Math.round(255 * Math.min(1, 2 * f));
        return (r << 16) | (gr << 8) | 0x30;
    }

    /** Screen rectangle of a world box (null when any corner is behind the camera). */
    private static double[] project(AABB b) {
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double[] s = CameraMods.worldToScreen((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY, (i & 4) == 0 ? b.minZ : b.maxZ);
            if (s == null) return null;
            x0 = Math.min(x0, s[0]); y0 = Math.min(y0, s[1]); x1 = Math.max(x1, s[0]); y1 = Math.max(y1, s[1]);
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
