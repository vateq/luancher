package net.minecraft.world.entity;

/** Small player hierarchy for bytecode verification without bootstrapping Minecraft registries. */
public class Entity implements dev.luancher.mod.mixin.EntityAccessor {
    public void luancher$unsetRemoved() { removed = false; }
    public net.minecraft.world.phys.AABB luancher$makeBoundingBox() { return null; }
    private double y = 64, z = 1;
    private float yaw, pitch;
    public float getYRot() { return yaw; }
    public float getXRot() { return pitch; }
    public void setYRot(float value) { if (Float.isFinite(value)) yaw = value; }
    public void setXRot(float value) { if (Float.isFinite(value)) pitch = Math.clamp(value % 360, -90, 90); }
    public float yRotO, xRotO;
    public void snapTo(double x, double y, double z, float yaw, float pitch) {
        this.x = x; this.y = y; this.z = z;
        setYRot(yaw);
        setXRot(pitch);
        yRotO = getYRot();
        xRotO = getXRot();
    }
    public enum RemovalReason { DISCARDED }
    private int id;
    public boolean removed;
    public java.util.UUID uuid = java.util.UUID.randomUUID();
    public java.util.UUID getUUID() { return uuid; }
    public double x;
    public boolean isRemoved() { return removed; }
    public boolean isSilent() { return false; }
    public double getX() { return x; }
    public double getY() { return y; }
    public double getZ() { return z; }
    public net.minecraft.core.BlockPos blockPosition() { return net.minecraft.core.BlockPos.containing(x, y, z); }
    public int getId() { return id; }
    public void setId(int value) { id = value; }
}
