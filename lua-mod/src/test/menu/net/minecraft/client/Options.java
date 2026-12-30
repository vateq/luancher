package net.minecraft.client;

public class Options {
    public int getEffectiveRenderDistance() { return 4; }
    public final KeyMapping keyJump = KeyMapping.jumpBinding();

    // ServicesApi links these method references during initialization. No test may change a client setting.
    public OptionInstance<?> framerateLimit() { throw new AssertionError(); }
    public OptionInstance<?> renderDistance() { throw new AssertionError(); }
    public OptionInstance<?> simulationDistance() { throw new AssertionError(); }
    public OptionInstance<?> fov() { throw new AssertionError(); }
    public OptionInstance<?> gamma() { throw new AssertionError(); }
    public OptionInstance<?> guiScale() { throw new AssertionError(); }
    public OptionInstance<?> enableVsync() { throw new AssertionError(); }
    public OptionInstance<?> fullscreen() { throw new AssertionError(); }
    public OptionInstance<?> bobView() { throw new AssertionError(); }
    public OptionInstance<?> particles() { throw new AssertionError(); }
    public OptionInstance<?> cloudStatus() { throw new AssertionError(); }
    public OptionInstance<?> entityShadows() { throw new AssertionError(); }
    public OptionInstance<?> entityDistanceScaling() { throw new AssertionError(); }
    public OptionInstance<?> ambientOcclusion() { throw new AssertionError(); }
    public OptionInstance<?> biomeBlendRadius() { throw new AssertionError(); }
    public OptionInstance<?> mipmapLevels() { throw new AssertionError(); }
    public OptionInstance<?> fovEffectScale() { throw new AssertionError(); }
    public OptionInstance<?> screenEffectScale() { throw new AssertionError(); }
    public OptionInstance<?> sensitivity() { throw new AssertionError(); }
    public OptionInstance<?> invertMouseY() { throw new AssertionError(); }
    public OptionInstance<?> autoJump() { throw new AssertionError(); }
    public OptionInstance<?> toggleSprint() { throw new AssertionError(); }
    public OptionInstance<?> toggleCrouch() { throw new AssertionError(); }
    public OptionInstance<?> chatScale() { throw new AssertionError(); }
    public OptionInstance<?> chatOpacity() { throw new AssertionError(); }
    public OptionInstance<?> chatWidth() { throw new AssertionError(); }
}
