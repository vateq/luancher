package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * A chest screen that exists only on the client. Clicks are reported to the owning script and never sent
 * to the server; closing it does not send a close packet either.
 */
public final class GhostInventoryScreen extends ContainerScreen {
    private static int nextId = 1;
    private static final MenuType<?>[] TYPES = {MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3,
        MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6};

    final int ghostId;
    final LuaScript owner;
    final SimpleContainer container;

    private GhostInventoryScreen(LuaScript owner, int ghostId, ChestMenu menu, SimpleContainer container, Component title) {
        super(menu, Minecraft.getInstance().player.getInventory(), title);
        this.owner = owner;
        this.ghostId = ghostId;
        this.container = container;
    }

    static GhostInventoryScreen open(LuaScript owner, int rows, String title, java.util.Map<Integer, ItemStack> items) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) throw new IllegalStateException("The player is not in a world");
        rows = Math.max(1, Math.min(6, rows));
        final int size = rows * 9;
        SimpleContainer container = new SimpleContainer(size);
        items.forEach((slot, stack) -> { if (slot >= 0 && slot < size) container.setItem(slot, stack); });
        // Negative-ish container id that the server never uses.
        ChestMenu menu = new ChestMenu(TYPES[rows - 1], 120, mc.player.getInventory(), container, rows);
        GhostInventoryScreen screen = new GhostInventoryScreen(owner, nextId++, menu, container, Component.literal(title));
        mc.gui.setScreen(screen);
        return screen;
    }

    static GhostInventoryScreen current(int id) {
        if (Minecraft.getInstance().gui.screen() instanceof GhostInventoryScreen g && g.ghostId == id) return g;
        return null;
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int button, ContainerInput input) {
        if (slot == null) return;
        boolean inChest = slot.container == container;
        owner.queue("ghostinv", (double) ghostId, (double) (slot.getContainerSlot() + 1), inChest, (double) button, input.name().toLowerCase());
    }

    void testClick(int slot) { slotClicked(menu.slots.get(slot), slot, 0, ContainerInput.PICKUP); }

    @Override
    public void onClose() {
        owner.queue("ghostinvclose", (double) ghostId);
        Minecraft.getInstance().gui.setScreen(null);
    }

    @Override
    public void removed() {
        // Skip menu.removed(player): nothing to return to the server, nothing to drop.
    }
}
