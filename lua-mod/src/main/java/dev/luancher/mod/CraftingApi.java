package dev.luancher.mod;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.mc;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;
import static dev.luancher.mod.LuaApi.str;

/**
 * CraftingService: the crafting grid of the player inventory (2x2, always there) or of an open crafting table (3x3),
 * the recipe book (the recipes the player has unlocked) and placing a recipe with it, like a click in the recipe book.
 */
public final class CraftingApi {
    private CraftingApi() {}

    private static AbstractCraftingMenu menu(LocalPlayer p) {
        if (p.containerMenu instanceof AbstractCraftingMenu m) return m;
        throw new IllegalStateException("The open window has no crafting grid (close it, or open a crafting table)");
    }

    @SuppressWarnings("unchecked")
    private static Map<RecipeDisplayId, RecipeDisplayEntry> known(LocalPlayer p) {
        try {
            Field f = net.minecraft.client.ClientRecipeBook.class.getDeclaredField("known");
            f.setAccessible(true);
            return (Map<RecipeDisplayId, RecipeDisplayEntry>) f.get(p.getRecipeBook());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read the recipe book: " + e);
        }
    }

    /** Fits a w x h grid? Only crafting recipes (not furnace etc.). */
    private static boolean fits(RecipeDisplay d, int w, int h) {
        if (d instanceof ShapedCraftingRecipeDisplay s) return s.width() <= w && s.height() <= h;
        if (d instanceof ShapelessCraftingRecipeDisplay s) return s.ingredients().size() <= w * h;
        return false;
    }

    private static String id(ItemStack s) { return BuiltInRegistries.ITEM.getKey(s.getItem()).toString(); }

    static void register(Map<String, LuaApi.Native> n) {
        // craftInfo(): {Type, Width, Height, Result = {id, count, name}, Grid = {ids...}}
        n.put("craftInfo", (sc, l) -> {
            LocalPlayer p = player();
            if (!(p.containerMenu instanceof AbstractCraftingMenu m)) return NIL;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("Type", m == p.inventoryMenu ? "inventory" : "crafting_table");
            out.put("Width", m.getGridWidth());
            out.put("Height", m.getGridHeight());
            var res = ServicesApi.itemFull(p, m.getResultSlot().getItem());
            if (res != null) out.put("Result", res);
            List<Object> grid = new ArrayList<>();
            for (Slot s : m.getInputGridSlots()) grid.add(s.getItem().isEmpty() ? "" : id(s.getItem()));
            out.put("Grid", grid);
            return of(out);
        });

        // craftRecipes(resultId or "", craftableOnly, anyGrid): recipes from the recipe book.
        n.put("craftRecipes", (sc, l) -> {
            LocalPlayer p = player();
            String want = l.isNoneOrNil(1) ? "" : str(l, 1);
            boolean onlyCraftable = !l.isNoneOrNil(2) && l.toBoolean(2);
            boolean anyGrid = !l.isNoneOrNil(3) && l.toBoolean(3);
            int w = 3, h = 3;
            StackedItemContents stacked = new StackedItemContents();
            p.getInventory().fillStackedContents(stacked);
            if (p.containerMenu instanceof AbstractCraftingMenu m) {
                if (!anyGrid) { w = m.getGridWidth(); h = m.getGridHeight(); }
                m.fillCraftSlotsStackedContents(stacked);
            }
            var ctx = SlotDisplayContext.fromLevel(p.level());
            List<Object> out = new ArrayList<>();
            for (RecipeDisplayEntry e : known(p).values()) {
                if (!fits(e.display(), w, h)) continue;
                List<ItemStack> res = e.resultItems(ctx);
                if (res.isEmpty() || res.get(0).isEmpty()) continue;
                ItemStack r = res.get(0);
                if (!want.isEmpty() && !id(r).equals(want)) continue;
                boolean can = e.canCraft(stacked);
                if (onlyCraftable && !can) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("Id", e.id().index());
                m.put("Result", id(r));
                m.put("Name", r.getHoverName().getString());
                m.put("Count", r.getCount());
                m.put("Craftable", can);
                m.put("Shapeless", e.display() instanceof ShapelessCraftingRecipeDisplay);
                m.put("NeedsTable", !fits(e.display(), 2, 2));
                out.add(m);
            }
            return of(out);
        });

        // craftPlace(recipeId, all): the recipe book click. all = as many as the items allow (shift-click in the book).
        n.put("craftPlace", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            AbstractCraftingMenu m = menu(p);
            mc().gameMode.handlePlaceRecipe(m.containerId, new RecipeDisplayId((int) l.toNumber(1)), !l.isNoneOrNil(2) && l.toBoolean(2));
            return of(true);
        });

        // craftFill(gridIndex 1-9, itemId, count): puts count items of that kind from the inventory into one grid slot.
        n.put("craftFill", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            AbstractCraftingMenu m = menu(p);
            int gi = (int) l.toNumber(1) - 1;
            List<Slot> grid = m.getInputGridSlots();
            if (gi < 0 || gi >= grid.size())
                throw new IllegalArgumentException("Grid slot " + (gi + 1) + " does not exist (the " + (grid.size() == 4 ? "inventory grid is 2x2: 1-4, open a crafting table for 3x3" : "grid is 3x3: 1-9") + ")");
            String want = str(l, 2);
            int count = l.isNoneOrNil(3) ? 1 : (int) l.toNumber(3);
            Slot target = grid.get(gi);
            if (!target.getItem().isEmpty() && !id(target.getItem()).equals(want))
                throw new IllegalStateException("Grid slot " + (gi + 1) + " already holds " + id(target.getItem()));
            if (!m.getCarried().isEmpty()) throw new IllegalStateException("An item is held on the cursor");
            var gm = mc().gameMode;
            int placed = 0;
            for (Slot src : m.slots) {
                if (placed >= count) break;
                if (src.container != p.getInventory() || src.getItem().isEmpty() || !id(src.getItem()).equals(want)) continue;
                ItemStack stack = src.getItem();
                if (!src.mayPickup(p) || !target.mayPlace(stack)) continue;
                if (!target.getItem().isEmpty() && !ItemStack.isSameItemSameComponents(target.getItem(), stack)) continue;
                int capacity = Math.min(stack.getMaxStackSize(), target.getMaxStackSize(stack));
                if (target.getItem().getCount() >= capacity) break;
                gm.handleContainerInput(m.containerId, src.index, 0, ContainerInput.PICKUP, p);
                try {
                    while (placed < count && !m.getCarried().isEmpty() && p.containerMenu == m) {
                        int before = target.getItem().getCount();
                        if (before >= capacity) break;
                        gm.handleContainerInput(m.containerId, target.index, 1, ContainerInput.PICKUP, p);
                        int added = target.getItem().getCount() - before;
                        if (added <= 0) break;
                        placed += added;
                    }
                } finally {
                    if (p.containerMenu == m && !m.getCarried().isEmpty())
                        gm.handleContainerInput(m.containerId, src.index, 0, ContainerInput.PICKUP, p);
                }
                if (p.containerMenu != m || !m.getCarried().isEmpty()) break;
            }
            return of(placed);
        });

        // craftClear(): every grid item back into the inventory.
        n.put("craftClear", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            AbstractCraftingMenu m = menu(p);
            for (Slot s : m.getInputGridSlots())
                if (!s.getItem().isEmpty()) mc().gameMode.handleContainerInput(m.containerId, s.index, 0, ContainerInput.QUICK_MOVE, p);
            return of(true);
        });

        // craftTake(all): takes the result into the inventory. all = shift-click (crafts as many as the grid allows).
        n.put("craftTake", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            AbstractCraftingMenu m = menu(p);
            Slot r = m.getResultSlot();
            if (r.getItem().isEmpty()) return of(0);
            int before = count(p, id(r.getItem()));
            String rid = id(r.getItem());
            var gm = mc().gameMode;
            if (!l.isNoneOrNil(1) && l.toBoolean(1)) {
                gm.handleContainerInput(m.containerId, r.index, 0, ContainerInput.QUICK_MOVE, p);
            } else {
                if (!m.getCarried().isEmpty()) throw new IllegalStateException("An item is held on the cursor");
                gm.handleContainerInput(m.containerId, r.index, 0, ContainerInput.PICKUP, p);
                // Put it into the inventory: a stack of the same item with room, else an empty slot.
                ItemStack c = m.getCarried();
                Slot best = null;
                for (Slot s : m.slots) {
                    if (s.container != p.getInventory() || !s.mayPlace(c)) continue;
                    ItemStack in = s.getItem();
                    if (!in.isEmpty() && ItemStack.isSameItemSameComponents(in, c) && in.getCount() + c.getCount() <= in.getMaxStackSize()) { best = s; break; }
                    if (in.isEmpty() && best == null && s.getContainerSlot() < 36) best = s;
                }
                if (best != null) gm.handleContainerInput(m.containerId, best.index, 0, ContainerInput.PICKUP, p);
            }
            return of(Math.max(0, count(p, rid) - before));
        });
    }

    private static int count(LocalPlayer p, String itemId) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty() && id(s).equals(itemId)) n += s.getCount(); }
        ItemStack c = p.containerMenu.getCarried();
        if (!c.isEmpty() && id(c).equals(itemId)) n += c.getCount();
        return n;
    }
}
