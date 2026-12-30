package net.minecraft.client.particle;

public class SingleQuadParticle extends Particle {
    public float r = 1, g = 1, b = 1, quad = 1;
    @Override public Particle scale(float value) { quad *= value; return super.scale(value); }
    public void setColor(float r, float g, float b) { this.r = r; this.g = g; this.b = b; }
}
