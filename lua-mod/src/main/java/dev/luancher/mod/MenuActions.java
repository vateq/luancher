package dev.luancher.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundContainerSlotStateChangedPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundRecipeBookChangeSettingsPacket;
import net.minecraft.network.protocol.game.ServerboundSelectBundleItemPacket;
import net.minecraft.world.inventory.CrafterMenu;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import party.iroiro.luajava.Lua;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Validate the snapshot and current client state immediately before sending one vanilla packet. */
final class MenuActions {
    private MenuActions() {}

    // Server menu IDs can be reused. Compare object identities without retaining a level or a screen.
    static final class Identity {
        private WeakReference<Object> previous = new WeakReference<>(null);
        private long revision;

        long of(Object current) {
            if (previous.get() != current) {
                previous = new WeakReference<>(current);
                revision++;
            }
            return revision;
        }
    }

    private static final Identity LEVEL = new Identity();
    private static final Identity MENU = new Identity();

    static void register(Map<String, LuaApi.Native> n) {
        n.put("actionContext", (sc, l) -> absent() ? NIL : of(LEVEL.of(mc().level), MENU.of(mc().player.containerMenu)));
        n.put("bundleInfo", (sc, l) -> bundle(l));
        n.put("selectBundle", (sc, l) -> selectBundle(l));
        n.put("crafterSlot", (sc, l) -> crafter(l));
        n.put("recipeSettings", (sc, l) -> settings(l));
        n.put("pickBlock", (sc, l) -> pickBlock(l));
        n.put("pickEntity", (sc, l) -> pickEntity(l));
    }

    static String stale(long level, long menu, double expectedLevel, double expectedMenu) {
        if (expectedLevel != level) return "world_changed";
        if (expectedMenu != menu) return "menu_changed";
        return null;
    }

    private static String changed(Lua l) {
        if (absent() || mc().gameMode == null || mc().getConnection() == null) return "no_world";
        if (mc().gui.screen() instanceof GhostInventoryScreen) return "ghost";
        return stale(LEVEL.of(mc().level), MENU.of(mc().player.containerMenu), l.toNumber(1), l.toNumber(2));
    }

    private static Object[] bundle(Lua l) {
        if (absent()) return NIL;
        if (mc().gui.screen() instanceof GhostInventoryScreen) return of(null, "ghost");
        var player = mc().player;
        var menu = player.containerMenu;
        int index = integer(l, 1, 1, 512) - 1;
        if (index >= menu.slots.size()) return of(null, "invalid_slot");
        var slot = menu.getSlot(index);
        var item = slot.getItem();
        var contents = item.get(DataComponents.BUNDLE_CONTENTS);
        if (contents == null) return of(null, "not_bundle");
        var data = new LinkedHashMap<>(stack(item));
        data.put("MenuId", menu.containerId);
        data.put("StateId", menu.getStateId());
        data.put("Slot", index + 1);
        boolean own = slot.container == player.getInventory();
        data.put("PlayerSlot", own);
        if (own) data.put("PlayerSlotIndex", slot.getContainerSlot() + 1);
        data.put("Selected", contents.getSelectedItemIndex() + 1);
        data.put("SelectableCount", contents.getNumberOfItemsToShow());
        var items = new ArrayList<Object>();
        for (var entry : contents.items()) {
            if (items.size() == 64) { data.put("Truncated", true); break; }
            items.add(stack(entry.create()));
        }
        data.put("Items", items);
        return of(data);
    }

    static ServerboundSelectBundleItemPacket bundlePacket(int slot, int choice) {
        return new ServerboundSelectBundleItemPacket(slot - 1, choice - 1);
    }

    private static Object[] selectBundle(Lua l) {
        String reason = changed(l);
        if (reason != null) return of(false, reason);
        var player = mc().player;
        var menu = player.containerMenu;
        if (player.isSpectator()) return of(false, "spectator");
        if (menu.containerId != l.toNumber(3)) return of(false, "menu_changed");
        if (menu.getStateId() != l.toNumber(4)) return of(false, "state_changed");
        int slot = integer(l, 5, 1, 512), choice = integer(l, 6, 0, 64);
        if (slot > menu.slots.size() || !menu.getSlot(slot - 1).isActive()) return of(false, "invalid_slot");
        var stack = menu.getSlot(slot - 1).getItem();
        var contents = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (contents == null || ItemStack.hashItemAndComponents(stack) != l.toNumber(7)
            || contents.getSelectedItemIndex() + 1 != l.toNumber(8)) return of(false, "item_changed");
        if (choice > contents.getNumberOfItemsToShow()) return of(false, "invalid_choice");
        // The server toggles an already selected index off. A selection request is idempotent.
        if (contents.getSelectedItemIndex() + 1 == choice) return of(false, "unchanged");
        player.connection.send(bundlePacket(slot, choice));
        // Like BundleMouseActions, mirror the selection locally. The server does not echo it.
        BundleItem.toggleSelectedItem(stack, choice - 1);
        return of(true);
    }

    static ServerboundContainerSlotStateChangedPacket crafterPacket(int menuId, int slot, boolean enabled) {
        return new ServerboundContainerSlotStateChangedPacket(slot - 1, menuId, enabled);
    }

    private static Object[] crafter(Lua l) {
        String reason = changed(l);
        if (reason != null) return of(false, reason);
        var player = mc().player;
        if (player.isSpectator()) return of(false, "spectator");
        if (!(player.containerMenu instanceof CrafterMenu menu) || menu.containerId != l.toNumber(3))
            return of(false, "menu_changed");
        int slot = integer(l, 4, 1, 9);
        boolean enabled = l.toBoolean(5);
        boolean disabled = menu.isSlotDisabled(slot - 1);
        if (disabled != l.toBoolean(6)) return of(false, "state_changed");
        if (enabled == !disabled) return of(false, "unchanged");
        if (menu.getSlot(slot - 1).hasItem()) return of(false, "occupied");
        if (!menu.getCarried().isEmpty()) return of(false, "cursor_busy");
        player.connection.send(crafterPacket(menu.containerId, slot, enabled));
        menu.setSlotState(slot - 1, enabled);
        return of(true);
    }

    static ServerboundRecipeBookChangeSettingsPacket settingsPacket(RecipeBookType type, boolean open, boolean filtering) {
        return new ServerboundRecipeBookChangeSettingsPacket(type, open, filtering);
    }

    private static Object[] settings(Lua l) {
        String reason = changed(l);
        if (reason != null) return of(false, reason);
        var player = mc().player;
        var book = player.getRecipeBook();
        var type = RecipeBookType.valueOf(str(l, 3));
        boolean open = l.toBoolean(4), filtering = l.toBoolean(5);
        if (book.isOpen(type) != l.toBoolean(6) || book.isFiltering(type) != l.toBoolean(7))
            return of(false, "state_changed");
        if (book.isOpen(type) == open && book.isFiltering(type) == filtering) return of(false, "unchanged");
        player.connection.send(settingsPacket(type, open, filtering));
        book.setBookSetting(type, open, filtering);
        return of(true);
    }

    static ServerboundPickItemFromBlockPacket blockPacket(BlockPos pos, boolean includeData) {
        return new ServerboundPickItemFromBlockPacket(pos, includeData);
    }

    private static Object[] pickBlock(Lua l) {
        String reason = changed(l);
        if (reason != null) return of(false, reason);
        var player = mc().player;
        if (!player.isCreative()) return of(false, "not_creative");
        var pos = new BlockPos(integer(l, 3, Integer.MIN_VALUE, Integer.MAX_VALUE),
            integer(l, 4, Integer.MIN_VALUE, Integer.MAX_VALUE), integer(l, 5, Integer.MIN_VALUE, Integer.MAX_VALUE));
        if (!(mc().hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
            || !pos.equals(hit.getBlockPos())) return of(false, "target_changed");
        if (!WorldData.available(mc().level, pos)) return of(false, "unloaded");
        if (!player.isWithinBlockInteractionRange(pos, 0)) return of(false, "out_of_range");
        var state = mc().level.getBlockState(pos);
        if (state.isAir() || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(str(l, 6)))
            return of(false, "target_changed");
        player.connection.send(blockPacket(pos, l.toBoolean(7)));
        return of(true);
    }

    static ServerboundPickItemFromEntityPacket entityPacket(int id, boolean includeData) {
        return new ServerboundPickItemFromEntityPacket(id, includeData);
    }

    private static Object[] pickEntity(Lua l) {
        String reason = changed(l);
        if (reason != null) return of(false, reason);
        var player = mc().player;
        if (!player.isCreative()) return of(false, "not_creative");
        var entity = EntityData.target();
        if (entity == null || entity.isRemoved() || entity.getId() != l.toNumber(3)
            || !entity.getUUID().toString().equals(str(l, 4))) return of(false, "target_changed");
        if (!player.isWithinEntityInteractionRange(entity, 0)) return of(false, "out_of_range");
        player.connection.send(entityPacket(entity.getId(), l.toBoolean(5)));
        return of(true);
    }
}
