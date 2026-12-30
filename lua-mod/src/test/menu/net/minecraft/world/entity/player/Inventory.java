package net.minecraft.world.entity.player;

import net.minecraft.world.item.ItemStack;

public class Inventory {
    private int selected;
    public int getSelectedSlot() { return selected; }
    public void setSelectedSlot(int index) {
        if (index < 0 || index >= 9) throw new IllegalArgumentException("Invalid selected slot");
        selected = index;
    }
    private final ItemStack[] slots = new ItemStack[43];
    public ItemStack getItem(int slot) { return slot >= slots.length || slots[slot] == null ? ItemStack.EMPTY : slots[slot]; }
    public void setItem(int slot, ItemStack item) { if (slot < slots.length) slots[slot] = java.util.Objects.requireNonNull(item); }
    public int getContainerSize() { return slots.length; }
}
