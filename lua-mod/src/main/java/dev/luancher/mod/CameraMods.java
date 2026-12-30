package dev.luancher.mod;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** CameraService state: freecam, freelook, zoom, third-person distance, no hurt-cam / no bobbing. */
final class CameraMods {
    private CameraMods() {}

    static volatile boolean freecam, freelook, noHurtCam, noBob, clip;
    static volatile double freecamSpeed = 1;
    // Freecam options (CameraService.SetFreecam(true, {...})): the crosshair targets from the camera, the player turns
    // to what the camera targets, the mouse wheel changes the speed, and freecam turns off on damage / death.
    static volatile boolean freecamRotate = true, freecamToggleOnDamage, freecamToggleOnDeath = true;
    static volatile double freecamScroll = 0.25;
    private static int lastHurt;
    static volatile double zoom = 1, distance = -1;
    private record Distance(double blocks, boolean clip) {}
    private record View(boolean fly, boolean look, double speed, boolean rotate, double scroll,
                        boolean damage, boolean death, double x, double y, double z, float yaw, float pitch) {}
    private static final LocalLayers<View> views = new LocalLayers<>();
    private static final LocalLayers<Distance> distances = new LocalLayers<>();
    private static final LocalLayers<Double> zooms = new LocalLayers<>();
    private static final LocalLayers<Boolean> hurt = new LocalLayers<>(), bob = new LocalLayers<>();
    private static final View DEFAULT = new View(false, false, 1, true, 0.25, false, true, 0, 0, 0, 0, 0);

    static void setDistance(LuaScript sc, double value, boolean clipping) {
        distances.put(sc, new Distance(value, clipping));
        distance = value;
        clip = clipping;
    }

    static void setZoom(LuaScript sc, double value) { zoom = zooms.put(sc, value); }
    static void setNoHurt(LuaScript sc, boolean value) { noHurtCam = hurt.put(sc, value); }
    static void setNoBob(LuaScript sc, boolean value) { noBob = bob.put(sc, value); }

    private static View capture() {
        return new View(freecam, freelook, freecamSpeed, freecamRotate, freecamScroll, freecamToggleOnDamage,
            freecamToggleOnDeath, x, y, z, yaw, pitch);
    }

    private static void restore(View view) {
        freecam = view.fly;
        freelook = view.look;
        freecamSpeed = view.speed;
        freecamRotate = view.rotate;
        freecamScroll = view.scroll;
        freecamToggleOnDamage = view.damage;
        freecamToggleOnDeath = view.death;
        lastHurt = 0;
        setFreecamPosition(view.x, view.y, view.z);
        yaw = view.yaw;
        pitch = view.pitch;
    }

    static void levelChanged() {
        views.clear();
        restore(DEFAULT);
    }

    static void beginView(LuaScript sc) {
        View current = capture();
        views.update(current);
        views.put(sc, current);
    }
    // freecam position (this tick and last tick, for smooth movement) and the free yaw/pitch
    static double x, y, z, ox, oy, oz;
    static float yaw, pitch;

    static void setFreecam(LuaScript sc, boolean on, double speed) {
        Minecraft mc = Minecraft.getInstance();
        beginView(sc);
        if (on && !freecam && mc.player != null) {
            Camera cam = mc.gameRenderer.mainCamera();
            Vec3 p = cam.isInitialized() ? cam.position() : mc.player.getEyePosition();
            x = ox = p.x; y = oy = p.y; z = oz = p.z;
            yaw = mc.player.getYRot(); pitch = mc.player.getXRot();
            freelook = false;
        }
        freecam = on;
        freecamSpeed = speed;
    }

    static void setFreelook(LuaScript sc, boolean on) {
        Minecraft mc = Minecraft.getInstance();
        beginView(sc);
        if (on && !freelook && mc.player != null) { yaw = mc.player.getYRot(); pitch = mc.player.getXRot(); freecam = false; }
        freelook = on;
    }

    /** Mouse movement goes here instead of the player while freecam / freelook is on. Same math as Entity.turn. */
    static void turn(double dx, double dy) {
        yaw += (float) dx * 0.15f;
        pitch = Mth.clamp(pitch + (float) dy * 0.15f, -90f, 90f);
    }

    static void tick(Minecraft mc) {
        if (!freecam) return;
        if (mc.player == null) { freecam = false; return; }
        var pl = mc.player;
        if (freecamToggleOnDeath && pl.isDeadOrDying()) { freecam = false; return; }
        if (freecamToggleOnDamage && pl.hurtTime > 0 && lastHurt == 0) { freecam = false; lastHurt = pl.hurtTime; return; }
        lastHurt = pl.hurtTime;
        if (freecamRotate && mc.hitResult != null && mc.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
            // the player looks at what the camera targets, so using and hitting it works like Meteor's "rotate"
            Vec3 eye = pl.getEyePosition(), t = mc.hitResult.getLocation();
            double dx = t.x - eye.x, dy = t.y - eye.y, dz = t.z - eye.z;
            float ry = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
            float rx = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
            pl.setYRot(ry);
            pl.setXRot(Mth.clamp(rx, -90f, 90f));
            pl.setYHeadRot(ry);
        }
        ox = x; oy = y; oz = z;
        if (mc.gui.screen() != null) return;
        var o = mc.options;
        double f = (o.keyUp.isDown() ? 1 : 0) - (o.keyDown.isDown() ? 1 : 0);
        double s = (o.keyLeft.isDown() ? 1 : 0) - (o.keyRight.isDown() ? 1 : 0);
        double u = (o.keyJump.isDown() ? 1 : 0) - (o.keyShift.isDown() ? 1 : 0);
        double speed = freecamSpeed * (o.keySprint.isDown() ? 2 : 1);
        double ry = Math.toRadians(yaw), rp = Math.toRadians(pitch);
        // forward follows where you look (also up and down), strafing stays horizontal
        double fx = -Math.sin(ry) * Math.cos(rp), fy = -Math.sin(rp), fz = Math.cos(ry) * Math.cos(rp);
        double sx = Math.cos(ry), sz = Math.sin(ry);
        x += (fx * f + sx * s) * speed;
        y += (fy * f + u) * speed;
        z += (fz * f + sz * s) * speed;
    }

    /** The mouse wheel in freecam changes the speed. True when it was used. */
    static boolean scroll(double amount) {
        Minecraft mc = Minecraft.getInstance();
        if (!freecam || freecamScroll <= 0 || mc.gui.screen() != null || amount == 0) return false;
        freecamSpeed = Math.max(0.05, Math.min(10, freecamSpeed + Math.signum(amount) * freecamScroll * Math.max(0.2, freecamSpeed)));
        return true;
    }

    /** The crosshair target seen from the free camera (blocks and entities), like the normal one from the eyes. */
    static net.minecraft.world.phys.HitResult freecamPick(double blockRange, double entityRange, float partial) {
        Minecraft mc = Minecraft.getInstance();
        var pl = mc.player;
        Vec3 from = freecamPos(partial);
        Vec3 look = net.minecraft.world.entity.Entity.calculateViewVector(pitch, yaw);
        double range = Math.max(blockRange, entityRange);
        Vec3 to = from.add(look.scale(range));
        net.minecraft.world.phys.HitResult block = mc.level.clip(new net.minecraft.world.level.ClipContext(from, to,
            net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, pl));
        double best = block.getLocation().distanceToSqr(from);
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(from, from).expandTowards(look.scale(range)).inflate(1);
        var ent = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(pl, from, to, box,
            e -> !e.isSpectator() && e.isPickable() && e != pl, best);
        if (ent != null && ent.getLocation().distanceToSqr(from) < best) {
            return ent.getLocation().distanceToSqr(from) > entityRange * entityRange ? miss(ent.getLocation(), from) : ent;
        }
        if (block.getType() != net.minecraft.world.phys.HitResult.Type.MISS && best > blockRange * blockRange) return miss(block.getLocation(), from);
        return block;
    }

    private static net.minecraft.world.phys.HitResult miss(Vec3 at, Vec3 from) {
        Vec3 d = from.subtract(at);
        return net.minecraft.world.phys.BlockHitResult.miss(at, net.minecraft.core.Direction.getApproximateNearest(d.x, d.y, d.z), net.minecraft.core.BlockPos.containing(at));
    }

    static void setFreecamPosition(double nx, double ny, double nz) { x = ox = nx; y = oy = ny; z = oz = nz; }

    static Vec3 freecamPos(float partial) {
        return new Vec3(Mth.lerp(partial, ox, x), Mth.lerp(partial, oy, y), Mth.lerp(partial, oz, z));
    }

    static void releaseOwnedBy(LuaScript sc) { end(sc, false); }

    static void end(LuaScript sc, boolean success) {
        if (views.end(sc, success)) restore(views.get(DEFAULT));
        if (zooms.end(sc, success)) zoom = zooms.get(1d);
        if (distances.end(sc, success)) {
            var value = distances.get(new Distance(-1, false));
            distance = value.blocks;
            clip = value.clip;
        }
        if (hurt.end(sc, success)) noHurtCam = hurt.get(false);
        if (bob.end(sc, success)) noBob = bob.get(false);
    }

    /** World position to Lua UI coordinates: {x, y, onScreen}. null when behind the camera. */
    static double[] worldToScreen(double wx, double wy, double wz) {
        Minecraft mc = Minecraft.getInstance();
        Camera cam = mc.gameRenderer.mainCamera();
        if (!cam.isInitialized()) return null;
        Vec3 c = cam.position();
        Matrix4f m = cam.getViewRotationProjectionMatrix(new Matrix4f());
        Vector4f v = new Vector4f((float) (wx - c.x), (float) (wy - c.y), (float) (wz - c.z), 1f);
        m.transform(v);
        if (v.w <= 0.0001f) return null;
        double nx = v.x / v.w, ny = v.y / v.w;
        double[] vp = UiApi.viewport();
        return new double[]{(nx + 1) / 2 * vp[0], (1 - ny) / 2 * vp[1], Math.abs(nx) <= 1 && Math.abs(ny) <= 1 ? 1 : 0};
    }
}
