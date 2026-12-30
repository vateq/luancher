package net.minecraft.client.gui;

import net.minecraft.client.gui.screens.Screen;

public class Gui {
    public Hud hud = new Hud();
    public Screen menu = new Screen();
    public Screen screen() { return menu; }
    public void setScreen(Screen screen) { throw new AssertionError("Unexpected screen change"); }
}
