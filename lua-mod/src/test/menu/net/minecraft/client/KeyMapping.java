package net.minecraft.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;

/** Only the space binding is configured. No device input or platform operations. */
public class KeyMapping {
    public static boolean simulated;
    public boolean down;
    private static KeyMapping jump;
    private int clicks;
    static KeyMapping jumpBinding() { return jump = new KeyMapping(); }
    public boolean consumeClick() {
        if (clicks == 0) return false;
        clicks--;
        return true;
    }
    public String saveString() { return "key.keyboard.space"; }
    private static boolean bound(Key key) { return jump != null && key == InputConstants.getKey(jump.saveString()); }
    public static void click(Key key) { if (bound(key)) jump.clicks++; }
    public static void set(Key key, boolean value) {
        simulated = value;
        if (bound(key)) jump.setDown(value);
    }
    public void setDown(boolean value) { down = value; }
}
