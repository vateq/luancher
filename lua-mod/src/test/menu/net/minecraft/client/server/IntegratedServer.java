package net.minecraft.client.server;

/** Singleplayer publication status only, with no socket or server thread. */
public class IntegratedServer {
    public boolean published;
    public boolean isPublished() { return published; }
}
