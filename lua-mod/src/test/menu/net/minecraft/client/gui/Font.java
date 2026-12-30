package net.minecraft.client.gui;

public class Font {
    public int width(String text) { return text.codePointCount(0, text.length()) * 5; }
}
