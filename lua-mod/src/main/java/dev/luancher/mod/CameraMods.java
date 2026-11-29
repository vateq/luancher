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
    static volatile double zoom = 1, distance = -1;
    static volatile LuaScript owner;
    // freecam position (this tick and last tick, for smooth movement) and the free yaw/pitch
    static double x, y, z, ox, oy, oz;
    static float yaw, pitch;

    static void setFreecam(LuaScript sc, boolean on, double speed) {
        Minecraft mc = Minecraft.getInstance();
        if (on && !freecam && mc.player != null) {
            Camera cam = mc.gameRenderer.mainCamera();
            Vec3 p = cam.isInitialized() ? cam.position() : mc.player.getEyePosition();
            x = ox = p.x; y = oy = p.y; z = oz = p.z;
            yaw = mc.player.getYRot(); pitch = mc.player.getXRot();
            freelook = false;
        }
        freecam = on;
        freecamSpeed = speed;
        owner = sc;
    }

    static void setFreelook(LuaScript sc, boolean on) {
        Minecraft mc = Minecraft.getInstance();
        if (on && !freelook && mc.player != null) { yaw = mc.player.getYRot(); pitch = mc.player.getXRot(); freecam = false; }
        freelook = on;
        owner = sc;
    }

    /** Mouse movement goes here instead of the player while freecam / freelook is on. Same math as Entity.turn. */
    static void turn(double dx, double dy) {
        yaw += (float) dx * 0.15f;
        pitch = Mth.clamp(pitch + (float) dy * 0.15f, -90f, 90f);
    }

    static void tick(Minecraft mc) {
        if (!freecam) return;
        if (mc.player == null) { freecam = false; return; }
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

    static Vec3 freecamPos(float partial) {
        return new Vec3(Mth.lerp(partial, ox, x), Mth.lerp(partial, oy, y), Mth.lerp(partial, oz, z));
    }

    static void releaseOwnedBy(LuaScript sc) {
        if (sc != null && owner != sc) return;
        freecam = freelook = noHurtCam = noBob = clip = false;
        zoom = 1; distance = -1; owner = null;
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
