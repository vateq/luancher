package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Luancher settings > Debug: what you look at (block / entity) and your own position, in a box on the left,
 * written the way the Lua API names them, so you can copy them into scripts.
 */
final class DebugHud {
    private DebugHud() {}

    private static String f(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    static void draw(GuiGraphicsExtractor g) {
        ClientConfig cfg = ClientConfig.get();
        if (!cfg.debugTargetBlock && !cfg.debugTargetEntity && !cfg.debugPlayer) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        HitResult hit = mc.hitResult;
        if (cfg.debugTargetBlock) {
            lines.add("Target block (Blocks.GetTarget)"); colors.add(Ui.ACCENT);
            if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
                BlockPos p = b.getBlockPos();
                var st = mc.level.getBlockState(p);
                lines.add(BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString()); colors.add(Ui.TEXT);
                lines.add("Position " + p.getX() + ", " + p.getY() + ", " + p.getZ() + "  Face " + b.getDirection().getName()); colors.add(Ui.TEXT);
                StringBuilder sb = new StringBuilder();
                for (var pr : st.getProperties()) {
                    if (sb.length() > 90) break;
                    sb.append(sb.length() == 0 ? "" : ", ").append(pr.getName()).append("=").append(st.getValue(pr));
                }
                if (sb.length() > 0) { lines.add(sb.toString()); colors.add(Ui.MUTED); }
                lines.add("Hardness " + f(st.getDestroySpeed(mc.level, p)) + "  Light " + mc.level.getMaxLocalRawBrightness(p.relative(b.getDirection()))); colors.add(Ui.MUTED);
            } else { lines.add("none"); colors.add(Ui.MUTED); }
        }
        if (cfg.debugTargetEntity) {
            lines.add("Target entity (EntityService.GetTarget)"); colors.add(Ui.ACCENT);
            if (hit instanceof EntityHitResult eh) {
                Entity e = eh.getEntity();
                lines.add(e.getName().getString() + "  (" + BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()) + ")"); colors.add(Ui.TEXT);
                lines.add("Id " + e.getId() + "  Distance " + f(e.distanceTo(mc.player))); colors.add(Ui.TEXT);
                Vec3 pos = e.position();
                lines.add("Position " + f(pos.x) + ", " + f(pos.y) + ", " + f(pos.z)); colors.add(Ui.TEXT);
                if (e instanceof LivingEntity le) { lines.add("Health " + f(le.getHealth()) + " / " + f(le.getMaxHealth()) + "  Armor " + le.getArmorValue()); colors.add(Ui.TEXT); }
                var box = e.getBoundingBox();
                lines.add("Hitbox " + f(box.getXsize()) + " x " + f(box.getYsize()) + " x " + f(box.getZsize()) + (Hitboxes.modified(e.getId()) ? "  (changed)" : "")); colors.add(Ui.MUTED);
            } else { lines.add("none"); colors.add(Ui.MUTED); }
        }
        if (cfg.debugPlayer) {
            var p = mc.player;
            lines.add("You (PlayerService)"); colors.add(Ui.ACCENT);
            lines.add("Position " + f(p.getX()) + ", " + f(p.getY()) + ", " + f(p.getZ())); colors.add(Ui.TEXT);
            Vec3 v = p.getDeltaMovement();
            lines.add("Velocity " + f(v.x) + ", " + f(v.y) + ", " + f(v.z) + (p.onGround() ? "  on ground" : "")); colors.add(Ui.TEXT);
            lines.add("Yaw " + f(p.getYRot() % 360) + "  Pitch " + f(p.getXRot()) + "  Slot " + (p.getInventory().getSelectedSlot() + 1)); colors.add(Ui.TEXT);
        }
        Font font = mc.font;
        int w = 0;
        for (String s : lines) w = Math.max(w, Ui.width(font, s));
        int x = 4, y = 30, h = lines.size() * 10;
        g.fill(x - 3, y - 3, x + w + 3, y + h + 1, 0x90000000);
        for (int i = 0; i < lines.size(); i++) Ui.text(g, font, lines.get(i), x, y + i * 10, colors.get(i), false);
    }
}
