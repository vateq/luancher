package net.minecraft.world.item;

/** Empty and unmodified stacks. These fixtures never have a component patch. */
public final class ItemStack {
    private static final Item AIR = new Item(), DEFAULT = new Item();
    public static final ItemStack EMPTY = new ItemStack(AIR, 0);
    private final int value;
    private final Item type;
    public ItemStack(int value) { this(DEFAULT, value); }
    public ItemStack(net.minecraft.world.level.ItemLike item, int count) {
        type = item.asItem();
        value = count;
    }
    public int value() { return getCount(); }
    public int getCount() { return isEmpty() ? 0 : value; }
    public boolean isEmpty() { return value <= 0 || type == AIR; }
    public Item getItem() { return isEmpty() ? AIR : type; }
    public static boolean matches(ItemStack a, ItemStack b) {
        return a == b || a.getCount() == b.getCount() && a.getItem() == b.getItem();
    }
    public ItemStack copy() { return isEmpty() ? EMPTY : new ItemStack(type, value); }
}
