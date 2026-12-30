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

    private record Target(int mode, double a, double b, double c, int entityId, long until, double speed) {
        boolean expired() { return until > 0 && System.currentTimeMillis() >= until; }
    }
    private static final LocalLayers<Target> targets = new LocalLayers<>();
    private static volatile Target current;
    private static volatile boolean turning;
    private static java.lang.ref.WeakReference<net.minecraft.client.player.LocalPlayer> subject = new java.lang.ref.WeakReference<>(null);
    private static float lastYaw, lastPitch;

    static boolean active() { return current != null; }
    static boolean turning() { return active() && turning; }

    static void start(LuaScript sc, int m, double x, double y, double z, int id, double seconds, double degPerTick) {
        var p = Minecraft.getInstance().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        if (!subject.refersTo(p)) { forget(); subject = new java.lang.ref.WeakReference<>(p); }
        if (!active() && !CameraMods.freelook) {
            CameraMods.yaw = lastYaw = p.getYRot();
            CameraMods.pitch = lastPitch = p.getXRot();
        }
        long until = seconds > 0 ? System.currentTimeMillis() + (long) (seconds * 1000) : 0;
        current = targets.put(sc, new Target(m, x, y, z, id, until, Math.max(0, degPerTick)));
        step(p);
    }

    static void forget() {
        targets.clear();
        subject.clear();
        current = null;
        turning = false;
    }

    private static boolean unchanged(net.minecraft.client.player.LocalPlayer p) {
        return p != null && subject.refersTo(p) && p.getYRot() == lastYaw && p.getXRot() == lastPitch;
    }

    private static void restoreView() {
        var p = Minecraft.getInstance().player;
        if (active() && unchanged(p) && !CameraMods.freelook) {
            p.setYRot(lastYaw = CameraMods.yaw);
            p.setXRot(lastPitch = CameraMods.pitch);
            p.setYHeadRot(CameraMods.yaw);
        }
        current = null;
        turning = false;
    }

    static void stop() { restoreView(); forget(); }

    static void stop(LuaScript owner) {
        if (!active()) return;
        targets.put(owner, null);
        restoreView();
    }

    static void end(LuaScript owner, boolean success) {
        if (targets.end(owner, success)) {
            var p = Minecraft.getInstance().player;
            var prior = targets.get(null);
            if (!unchanged(p)) { forget(); return; }
            if (prior == null || prior.expired()) restoreView();
            else { current = prior; step(p); }
        }
        if (current == null && !targets.hasPending()) forget();
    }

    static void tick(Minecraft mc) {
        if (!active()) return;
        if (mc.player == null || !subject.refersTo(mc.player)) { forget(); return; }
        if (current.expired()) { stop(); return; }
        step(mc.player);
    }

    private static void step(net.minecraft.client.player.LocalPlayer p) {
        int mode = current.mode, entityId = current.entityId;
        double a = current.a, b = current.b, c = current.c, speed = current.speed;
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
        p.setYRot(lastYaw = cy + dy);
        p.setXRot(lastPitch = cp + dp);
    }
}
