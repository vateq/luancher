package net.minecraft.client.particle;

public class Particle {
    private boolean alive = true;
    public float size = .2f;
    public Particle scale(float value) { size = .2f * value; return this; }
    public void remove() { alive = false; }
    public boolean isAlive() { return alive; }
}
