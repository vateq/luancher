package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/**
 * Silent look: the player (head, body, movement, hits, packets) turns to a target while the camera stays where the
 * user looks. The camera works like freelook (the mouse turns only the camera). W walks toward the target.
 * The target is followed every tick, so a point or an entity stays in view while the player moves.
 */
final class SilentLook {
    private SilentLook() {}

    private static volatile LuaScript owner;
    private static int mode;              // 0 angles, 1 point, 2 entity
    private static double a, b, c;        // yaw/pitch or x/y/z
    private static int entityId = -1;
    private static long until;
    private static double speed;          // degrees per tick, 0 = instant
    private static volatile boolean turning;

    static boolean active() { return owner != null; }
    static boolean turning() { return owner != null && turning; }

    static void start(LuaScript sc, int m, double x, double y, double z, int id, double seconds, double degPerTick) {
        var p = Minecraft.getInstance().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        if (owner == null && !CameraMods.freelook) {
            // The camera keeps the current view from now on.
            CameraMods.yaw = p.getYRot();
            CameraMods.pitch = p.getXRot();
        }
        mode = m; a = x; b = y; c = z; entityId = id;
        until = seconds > 0 ? System.currentTimeMillis() + (long) (seconds * 1000) : 0;
        speed = Math.max(0, degPerTick);
        turning = true;
        owner = sc;
        step(p);
    }

    /** Ends it: the player looks where the camera looks again. */
    static void stop() {
        if (owner == null) return;
        owner = null;
        turning = false;
        var p = Minecraft.getInstance().player;
        if (p != null && !CameraMods.freelook) {
            p.setYRot(CameraMods.yaw);
            p.setXRot(CameraMods.pitch);
            p.setYHeadRot(CameraMods.yaw);
        }
    }

    /** End of a client tick (after the player moved), so the turn is drawn smoothly between ticks. */
    static void tick(Minecraft mc) {
        if (owner == null) return;
        if (mc.player == null || !owner.isRunning() || (until > 0 && System.currentTimeMillis() >= until)) { stop(); return; }
        step(mc.player);
    }

    private static void step(net.minecraft.client.player.LocalPlayer p) {
        float yaw, pitch;
        if (mode == 0) { yaw = (float) a; pitch = (float) b; }
        else {
            double x = a, y = b, z = c;
            if (mode == 2) {
                Entity e = p.level().getEntity(entityId);
                if (e == null || e.isRemoved()) { stop(); return; }
                x = e.getX(); y = e.getEyeY(); z = e.getZ();
            }
            float[] r = Controls.anglesTo(x, y, z);
            yaw = r[0]; pitch = r[1];
        }
        pitch = Mth.clamp(pitch, -90f, 90f);
        float cy = p.getYRot(), cp = p.getXRot();
        float dy = Mth.wrapDegrees(yaw - cy), dp = pitch - cp;
        if (speed > 0) {
            float s = (float) speed;
            dy = Mth.clamp(dy, -s, s);
            dp = Mth.clamp(dp, -s, s);
        }
        turning = Math.abs(Mth.wrapDegrees(yaw - cy - dy)) > 0.5f || Math.abs(pitch - cp - dp) > 0.5f;
        p.setYRot(cy + dy);
        p.setXRot(cp + dp);
    }
}
