package dev.luancher.mod;

import net.minecraft.world.phys.Vec3;

/** Public bridge for the mixins (they live in another package; CameraMods stays package-private). */
public final class CameraHooks {
    private CameraHooks() {}
    public static boolean freecam() { return CameraMods.freecam; }
    public static boolean freelook() { return CameraMods.freelook || SilentLook.active(); }
    public static boolean noHurtCam() { return CameraMods.noHurtCam; }
    public static boolean noBob() { return CameraMods.noBob; }
    public static boolean clip() { return CameraMods.clip; }
    public static double zoom() { return CameraMods.zoom; }
    public static double distance() { return CameraMods.distance; }
    public static float yaw() { return CameraMods.yaw; }
    public static float pitch() { return CameraMods.pitch; }
    public static Vec3 freecamPos(float partial) { return CameraMods.freecamPos(partial); }
    public static void turn(double dx, double dy) { CameraMods.turn(dx, dy); }
    public static boolean scroll(double amount) { return CameraMods.scroll(amount); }
    public static net.minecraft.world.phys.HitResult freecamPick(double blockRange, double entityRange, float partial) {
        return CameraMods.freecamPick(blockRange, entityRange, partial);
    }

    public static void frame() {
        Controls.frame();
    }
}
