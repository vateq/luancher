package dev.luancher.mod;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.CrafterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import party.iroiro.luajava.Lua;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static dev.luancher.mod.LuaApi.*;

/** Read-only, per-call snapshots. No retained world, menu, player or script references. */
final class ClientReads {
    private ClientReads() {}

    static boolean absent() { return mc().level == null || mc().player == null; }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("menuState", (sc, l) -> absent() ? NIL : menu(l));
        n.put("entityIndex", (sc, l) -> absent() ? NIL :
            page(l, 1024, mc().level.entitiesForRendering().iterator(), ClientReads::entity));
        n.put("loadedChunks", (sc, l) -> absent() ? NIL : chunks(l, mc().level.getChunkSource()));
        n.put("useState", (sc, l) -> {
            if (absent()) return NIL;
            var player = mc().player;
            if (!player.isUsingItem()) return of(Map.of("RemainingTicks", 0));
            return of(Map.of("Hand", player.getUsedItemHand() == InteractionHand.MAIN_HAND ? "Main" : "Off",
                "RemainingTicks", player.getUseItemRemainingTicks(),
                "CooldownGroup", player.getCooldowns().getCooldownGroup(player.getUseItem()).toString()));
        });
        n.put("stationExtra", (sc, l) -> absent() ? NIL : station());
        n.put("simulationDistance", (sc, l) -> absent() ? NIL : of(mc().level.getServerSimulationDistance()));
        n.put("onlinePlayers", (sc, l) -> {
            if (absent()) return NIL;
            var connection = mc().player.connection;
            var listed = connection.getListedOnlinePlayers();
            return page(l, 1024, connection.getOnlinePlayers().iterator(), p -> player(p, listed.contains(p)));
        });
        n.put("rosterRevision", (sc, l) -> {
            if (absent()) return NIL;
            var connection = mc().player.connection;
            var listed = connection.getListedOnlinePlayers();
            int hash = 0, count = 0;
            for (var info : connection.getOnlinePlayers()) {
                if (count == MAX_SCAN) return of(Map.of("Count", count, "Revision", hash, "Truncated", true));
                count++;
                int key = info.getProfile().id().hashCode();
                int status = (listed.contains(info) ? 8 : 0) + (info.getGameMode() == null ? -1 : info.getGameMode().getId());
                // Combine the profile and status before the order-independent sum.
                int mixed = (key ^ (status * 0x9e3779b9)) * 0x85ebca6b;
                hash += mixed ^ (mixed >>> 16);
            }
            return of(Map.of("Count", count, "Revision", hash));
        });
    }

    static int integer(Lua l, int i, int min, int max) {
        double value = l.toNumber(i);
        if (!l.isNumber(i) || value != (int) value || value < min || value > max)
            throw new IllegalArgumentException("Expected integer argument #" + i + " from " + min + " to " + max);
        return (int) value;
    }

    static final int MAX_SCAN = 65536;

    static <T> Object[] page(Lua l, int max, Iterator<T> it, Function<T, ?> encode) {
        int start = l.isNoneOrNil(1) ? 0 : integer(l, 1, 0, MAX_SCAN - 1);
        int limit = l.isNoneOrNil(2) ? Math.min(256, max) : integer(l, 2, 1, max);
        return page(start, limit, it, encode);
    }

    // Only materialize the requested rows. Offsets refer to this live traversal, not a stored snapshot.
    static <T> Object[] page(int start, int limit, Iterator<T> it, Function<T, ?> encode) {
        if (start < 0 || start >= MAX_SCAN || limit < 1 || limit > 1024)
            throw new IllegalArgumentException("Invalid page offset or limit");
        for (int i = 0; i < start && it.hasNext(); i++) it.next();
        var rows = new ArrayList<Object>(Math.min(limit, 64));
        while (rows.size() < limit && start + rows.size() < MAX_SCAN && it.hasNext())
            rows.add(encode.apply(it.next()));
        if (!it.hasNext()) return of(rows, null);
        int next = start + rows.size();
        return next == MAX_SCAN ? of(rows, null, "scan_limit") : of(rows, next);
    }

    static Map<String, Object> stack(ItemStack item) {
        if (item.isEmpty()) return Map.of("Empty", true, "Count", 0);
        return Map.of("Empty", false, "Id", BuiltInRegistries.ITEM.getKey(item.getItem()).toString(),
            "Count", item.getCount(), "Damage", item.getDamageValue(),
            "ComponentHash", ItemStack.hashItemAndComponents(item));
    }

    private static Object[] menu(Lua l) {
        var player = mc().player;
        var menu = player.containerMenu;
        if (mc().gui.screen() instanceof GhostInventoryScreen) return of(null, "ghost");
        if (!l.isNoneOrNil(1) && integer(l, 1, 0, Integer.MAX_VALUE) != menu.containerId)
            return of(null, "menu_changed");
        var carried = menu.getCarried();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("MenuId", menu.containerId);
        data.put("StateId", menu.getStateId());
        data.put("Carried", stack(carried));
        // The change signal only needs the cursor stack and synchronization IDs.
        if (l.toBoolean(2)) return of(data);
        if (menu.slots.size() > 512) throw new IllegalStateException("Menu exceeds the limit of 512 slots");
        List<Object> slots = new ArrayList<>(menu.slots.size());
        for (var slot : menu.slots) {
            var row = new LinkedHashMap<>(stack(slot.getItem()));
            row.put("Slot", slots.size() + 1);
            row.put("Active", slot.isActive());
            row.put("CanTake", slot.mayPickup(player));
            row.put("MaxCount", slot.getMaxStackSize());
            if (!carried.isEmpty()) {
                row.put("CanPlaceCarried", slot.mayPlace(carried));
                row.put("CarriedLimit", slot.getMaxStackSize(carried));
            }
            if (slot.container == player.getInventory()) row.put("PlayerSlot", slot.getContainerSlot() + 1);
            slots.add(row);
        }
        data.put("Slots", slots);
        return of(data);
    }

    private static Object[] station() {
        var menu = mc().player.containerMenu;
        if (menu instanceof CartographyTableMenu table) {
            return of(Map.of("Type", "CartographyTable", "MenuId", table.containerId,
                "Map", stack(table.getSlot(CartographyTableMenu.MAP_SLOT).getItem()),
                "Additional", stack(table.getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem()),
                "Result", stack(table.getSlot(CartographyTableMenu.RESULT_SLOT).getItem())));
        }
        if (menu instanceof CrafterMenu crafter) {
            var disabled = new ArrayList<Boolean>(9);
            var grid = new ArrayList<Object>(9);
            for (int i = 0; i < 9; i++) {
                disabled.add(crafter.isSlotDisabled(i));
                grid.add(stack(crafter.getSlot(i).getItem()));
            }
            // In 26.3 the non-interactive preview follows the player inventory, not the nine inputs.
            return of(Map.of("Type", "Crafter", "MenuId", crafter.containerId,
                "Powered", crafter.isPowered(), "Disabled", disabled, "Grid", grid,
                "Result", stack(crafter.slots.getLast().getItem())));
        }
        return NIL;
    }

    static Map<String, Object> entityRow(int id, String uuid, String type) {
        return Map.of("Id", id, "UUID", uuid, "Type", type);
    }

    private static Object entity(Entity entity) {
        return entityRow(entity.getId(), entity.getUUID().toString(),
            BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
    }

    static Map<String, Object> chunkRow(int x, int z) {
        return Map.of("ChunkX", x, "ChunkZ", z);
    }

    // Use fixed 26.3 field names only. Fail locally on a changed mapping, never request chunks as a fallback.
    static Object field(Class<?> owner, Object instance, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read " + owner.getSimpleName() + "." + name, e);
        }
    }

    private static Object[] chunks(Lua l, ClientChunkCache cache) {
        var storage = field(ClientChunkCache.class, cache, "storage");
        @SuppressWarnings("unchecked")
        var chunks = (AtomicReferenceArray<LevelChunk>) field(storage.getClass(), storage, "chunks");
        return page(l, 1024, loaded(chunks, chunk -> {
            var pos = chunk.getPos();
            return cache.getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false) == chunk;
        }), chunk -> chunkRow(chunk.getPos().x(), chunk.getPos().z()));
    }

    static <T> Iterator<T> loaded(AtomicReferenceArray<T> chunks, Predicate<T> current) {
        if (chunks.length() > MAX_SCAN) throw new IllegalStateException("Client chunk cache exceeds the scan limit");
        return IntStream.range(0, chunks.length()).mapToObj(chunks::get)
            .filter(Objects::nonNull).filter(current).iterator();
    }

    private static Object player(PlayerInfo info, boolean listed) {
        var profile = info.getProfile();
        return Map.of("UUID", profile.id().toString(), "Name", profile.name(), "Listed", listed,
            "Gamemode", info.getGameMode() == null ? "?" : info.getGameMode().getName(),
            "Ping", info.getLatency(), "Order", info.getTabListOrder());
    }
}
