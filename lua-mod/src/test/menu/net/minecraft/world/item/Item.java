package net.minecraft.world.item;

/** An item identity without a global registry, components or behavior. */
public class Item implements net.minecraft.world.level.ItemLike {
    public Item asItem() { return this; }
}
