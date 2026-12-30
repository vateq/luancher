package net.minecraft.world.level.block.state;

public final class BlockState {
    private final boolean air;
    public BlockState(boolean air) { this.air = air; }
    public boolean isAir() { return air; }
}
