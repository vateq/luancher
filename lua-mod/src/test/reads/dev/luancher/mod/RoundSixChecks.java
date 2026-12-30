package dev.luancher.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.inventory.RecipeBookType;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.luancher.mod.MenuActions.*;

public final class RoundSixChecks {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void menu() {
        var natives = new HashMap<String, LuaApi.Native>();
        SnapshotReads.register(natives);
        RecipeLayout.register(natives);
        MenuActions.register(natives);
        var actions = Set.of("selectBundle", "crafterSlot", "recipeSettings", "pickBlock", "pickEntity");
        check(natives.size() == 13 && natives.keySet().containsAll(actions));
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            var cooldowns = new ItemCooldowns();
            cooldowns.addCooldown(Identifier.parse("minecraft:shield"), 2);
            cooldowns.tick();
            var groups = (List<?>) SnapshotReads.cooldowns(lua, cooldowns)[0];
            check(groups.size() == 1 && groups.getFirst().equals(SnapshotReads.cooldown("minecraft:shield", 1, 0, 2)));
            cooldowns.tick();
            check(((List<?>) SnapshotReads.cooldowns(lua, cooldowns)[0]).isEmpty());
            for (var entry : natives.entrySet()) {
                var out = entry.getValue().call(null, lua);
                if (actions.contains(entry.getKey())) {
                    check(out.length == 2 && Boolean.FALSE.equals(out[0]) && out[1].equals("no_world"));
                } else check(out.length == 1 && out[0] == null);
            }
        }
        var a = new Identity();
        var menu = new String("1");
        long token = a.of(menu);
        check(token == a.of(menu) && token != a.of(new String("1")));
        check("menu_changed".equals(stale(1, 2, 1, 1)));
        check("world_changed".equals(stale(2, 1, 1, 1)));
        check(stale(2, 1, 2, 1) == null);
    }

    private static void packets() {
        var crafter = crafterPacket(14, 9, false);
        check(crafter.slotId() == 8 && crafter.containerId() == 14 && !crafter.newState());
        check(crafterPacket(3, 1, true).slotId() == 0);
        var bundle = bundlePacket(41, 1);
        check(bundle.slotId() == 40 && bundle.selectedItemIndex() == 0);
        check(bundlePacket(1, 0).selectedItemIndex() == -1);
        var settings = settingsPacket(RecipeBookType.BLAST_FURNACE, true, false);
        check(settings.getBookType() == RecipeBookType.BLAST_FURNACE && settings.isOpen() && !settings.isFiltering());
        var block = blockPacket(new BlockPos(-17, 61, 8), true);
        check(block.pos().getX() == -17 && block.pos().getZ() == 8 && block.includeData());
        var entity = entityPacket(55, false);
        check(entity.id() == 55 && !entity.includeData());
    }

    private static void reads() throws Exception {
        String id = SnapshotReads.saveId(Path.of("saves", "Island", "."));
        check(id.equals(SnapshotReads.saveId(Path.of("other", "Island"))));
        check(!id.equals(SnapshotReads.saveId(Path.of("saves", "Island2"))));
        var visited = new HashSet<String>();
        var area = SnapshotReads.area(-1, -17, 32, 32, (x, z) -> {
            check(visited.add((x >> 4) + "/" + (z >> 4)));
            return null;
        });
        check(visited.size() == 9 && area.size() == 1024);
        check(area.get(32).equals(Map.of("X", -1, "Z", -16, "Loaded", false)));
        check(area.getLast().equals(Map.of("X", 30, "Z", 14, "Loaded", false)));
        for (int[] args : new int[][]{{0, 0, 33, 1}, {0, 0, 1, 0}, {29999999, 0, 2, 1}}) {
            try {
                SnapshotReads.area(args[0], args[1], args[2], args[3], (x, z) -> { throw new AssertionError(); });
                throw new AssertionError();
            } catch (IllegalArgumentException expected) {}
        }
        var grid = RecipeLayout.grid(0, 2, 2, List.of(1, 0, 1, 2),
            i -> i == 0 ? null : Collections.nCopies(i == 2 ? 65 : 1, "wood"));
        var slots = (List<?>) grid.get("Slots");
        check(Boolean.TRUE.equals(grid.get("Truncated")) && slots.size() == 4);
        check(slots.get(1).equals(Map.of("Slot", 2, "Row", 1, "Column", 2, "Empty", true, "Choices", List.of())));
        check(((List<?>) ((Map<?, ?>) slots.get(3)).get("Choices")).size() == 64);
        var free = RecipeLayout.grid(2, 0, 0, List.of(1), i -> List.of("oak"));
        check(!free.containsKey("Width") && Boolean.FALSE.equals(free.get("Shaped")));
        var group = SnapshotReads.cooldown("shield", 15, 5, 25);
        check(group.get("RemainingTicks").equals(10) && group.get("Fraction").equals(0.5));
        check(SnapshotReads.cooldown("shield", 25, 5, 25) == null);
        var source = Class.forName("net.minecraft.world.item.ItemCooldowns", false, RoundSixChecks.class.getClassLoader());
        source.getDeclaredField("cooldowns");
        source.getDeclaredField("tickCount");
        var value = Class.forName(source.getName() + "$CooldownInstance", false, source.getClassLoader());
        value.getDeclaredField("startTime");
        value.getDeclaredField("endTime");
    }

    public static void main(String[] args) throws Exception {
        menu();
        reads();
        packets();
        System.out.println("PASS Java snapshots: 13 no-world calls, save identity, stale menu, area, grid, cooldowns, 5 vanilla packets");
    }
}
