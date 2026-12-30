package net.minecraft.client;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;

/** Inert menu and world fixtures. No client window, storage, network or input backend. */
public class Minecraft {
    private static final Minecraft CLIENT = new Minecraft();
    public static Minecraft getInstance() { return CLIENT; }
    private final Thread owner = Thread.currentThread();
    public final java.util.Queue<Runnable> tasks = new java.util.concurrent.ConcurrentLinkedQueue<>();
    public boolean isSameThread() { return Thread.currentThread() == owner; }
    public void execute(Runnable job) {
        if (isSameThread()) job.run();
        else tasks.add(job);
    }
    // Only the UI tests supply platform doubles. The separate client read tests compile net/** alone.
    public com.mojang.blaze3d.platform.TextInputManager input;
    public com.mojang.blaze3d.platform.TextInputManager textInputManager() { return input; }
    public final net.minecraft.client.gui.Font font = new net.minecraft.client.gui.Font();
    public com.mojang.blaze3d.platform.Window window;
    public com.mojang.blaze3d.platform.Window getWindow() { return window; }
    public final net.minecraft.client.renderer.GameRenderer gameRenderer = new net.minecraft.client.renderer.GameRenderer();
    public final Gui gui = new Gui();
    public ClientLevel level;
    public LocalPlayer player;
    public final Options options = new Options();
    public net.minecraft.client.multiplayer.MultiPlayerGameMode gameMode;
    public final net.minecraft.client.particle.ParticleEngine particleEngine = new net.minecraft.client.particle.ParticleEngine();
    public int getFps() { return 60; }
    public net.minecraft.client.server.IntegratedServer server;
    public net.minecraft.client.server.IntegratedServer getSingleplayerServer() { return server; }
    public boolean localServer = true;
    public boolean hasSingleplayerServer() { return localServer && server != null; }
    public int stops;
    public void stop() { stops++; }
    public ServerData getCurrentServer() { return null; }
    private final net.minecraft.client.sounds.SoundManager sounds = new net.minecraft.client.sounds.SoundManager();
    private final net.minecraft.client.renderer.texture.TextureManager textures = new net.minecraft.client.renderer.texture.TextureManager();
    public net.minecraft.client.sounds.SoundManager getSoundManager() { return sounds; }
    public net.minecraft.client.renderer.texture.TextureManager getTextureManager() { return textures; }
}
