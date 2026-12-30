package net.minecraft.client.gui;

import dev.luancher.mod.mixin.HudAccessor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.network.chat.Component;

public class Hud implements HudAccessor {
    private final BossHealthOverlay bars = new BossHealthOverlay();
    private Component title, subtitle;
    private int remaining, fadeIn = 10, stay = 70, fadeOut = 20;
    public int ticks;
    public BossHealthOverlay getBossOverlay() { return bars; }
    public int getGuiTicks() { return ticks; }
    public void setTimes(int in, int time, int out) {
        if (in >= 0) fadeIn = in;
        if (time >= 0) stay = time;
        if (out >= 0) fadeOut = out;
        if (remaining > 0) remaining = fadeIn + stay + fadeOut;
    }
    public void setTitle(Component value) { title = value; remaining = fadeIn + stay + fadeOut; }
    public void setSubtitle(Component value) { subtitle = value; }
    public void clearTitles() { title = subtitle = null; remaining = 0; }
    public Component luancher$overlayMessage() { return null; }
    public int luancher$overlayMessageTime() { return 0; }
    public Component luancher$title() { return title; }
    public Component luancher$subtitle() { return subtitle; }
    public int luancher$titleTime() { return remaining; }
    public void luancher$setTitleTime(int time) { remaining = time; }
    public int luancher$titleFadeIn() { return fadeIn; }
    public int luancher$titleStay() { return stay; }
    public int luancher$titleFadeOut() { return fadeOut; }
}
