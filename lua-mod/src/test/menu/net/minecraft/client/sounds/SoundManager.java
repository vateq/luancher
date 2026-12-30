package net.minecraft.client.sounds;

import net.minecraft.client.resources.sounds.SoundInstance;

public class SoundManager {
    public SoundInstance stopped;
    private final java.util.Set<SoundInstance> active = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    public SoundEngine.PlayResult play(SoundInstance sound) {
        active.add(sound);
        return SoundEngine.PlayResult.STARTED;
    }
    public SoundEventListener listener;
    public void addListener(SoundEventListener listener) { this.listener = listener; }
    public void removeListener(SoundEventListener listener) { if (this.listener == listener) this.listener = null; }
    public void stop(SoundInstance sound) { stopped = sound; active.remove(sound); }
    public boolean isActive(SoundInstance sound) { return active.contains(sound); }
}
