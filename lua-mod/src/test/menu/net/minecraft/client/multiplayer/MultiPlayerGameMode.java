package net.minecraft.client.multiplayer;

import dev.luancher.mod.Ghost;
import net.minecraft.world.level.GameType;

/** The real injections are verified by mixinChecks. Mirror vanilla's mode history here. */
public class MultiPlayerGameMode {
    private GameType mode = GameType.SURVIVAL;
    private GameType previous;
    public int writes;
    public void setLocalMode(GameType value) {
        Ghost.onModeWrite(this);
        writes++;
        if (value != mode) previous = mode;
        mode = value;
    }
    public void setLocalMode(GameType value, GameType last) {
        Ghost.onModeWrite(this);
        writes++;
        mode = value;
        previous = last;
    }
    public GameType getPlayerMode() { return mode; }
    public GameType getPreviousPlayerMode() { return previous; }
}
