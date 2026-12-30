package net.minecraft.client.renderer.texture;

import net.minecraft.resources.Identifier;

public class TextureManager {
    public Identifier released;
    public void release(Identifier id) { released = id; }
}
