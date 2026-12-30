package net.minecraft.client.gui;

/** Counts draw calls with a real JOML pose stack. No graphics or window backend. */
public class GuiGraphicsExtractor {
    private final org.joml.Matrix3x2fStack stack = new org.joml.Matrix3x2fStack(64);
    public int labels, fills, clips;
    public float checksum;
    public org.joml.Matrix3x2fStack pose() { return stack; }
    public void fill(int x, int y, int right, int bottom, int color) { fills++; }
    public void outline(int x, int y, int w, int h, int color) { fills++; }
    public void enableScissor(int x, int y, int right, int bottom) { clips++; }
    public void disableScissor() { clips--; }
    public void text(Font font, String text, int x, int y, int color, boolean shadow) {
        labels++;
        checksum += stack.m20() + stack.m21() + text.length() + x + y;
    }
}
