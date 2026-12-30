package net.minecraft.client;

import org.joml.Matrix4f;
import net.minecraft.world.phys.Vec3;

public class Camera {
    public boolean isInitialized() { return true; }
    public float yRot() { return 0; }
    public float xRot() { return 0; }
    public Vec3 position() { return Vec3.ZERO; }
    public Matrix4f getViewRotationProjectionMatrix(Matrix4f out) {
        return out.setPerspective(1.2f, 16f / 9f, 0.1f, 300f);
    }
}
