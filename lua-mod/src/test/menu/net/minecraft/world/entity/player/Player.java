package net.minecraft.world.entity.player;

public class Player extends net.minecraft.world.entity.LivingEntity {
    private final Inventory inventory = new Inventory();
    public Inventory getInventory() { return inventory; }
}
