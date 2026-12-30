package dev.luancher.mod;

import net.minecraft.client.ClientRecipeBook;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.crafting.display.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Read the actual display slots, including gaps that crafting requirements discard. */
final class RecipeLayout {
    private RecipeLayout() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("recipeGrid", (sc, l) -> {
            if (absent()) return NIL;
            int id = integer(l, 1, 0, Integer.MAX_VALUE);
            var known = (Map<?, ?>) field(ClientRecipeBook.class, mc().player.getRecipeBook(), "known");
            var entry = (RecipeDisplayEntry) known.get(new RecipeDisplayId(id));
            if (entry == null) return of(null, "unknown_recipe");
            List<SlotDisplay> inputs;
            int width = 0, height = 0;
            if (entry.display() instanceof ShapedCraftingRecipeDisplay shaped) {
                width = shaped.width();
                height = shaped.height();
                inputs = shaped.ingredients();
            } else if (entry.display() instanceof ShapelessCraftingRecipeDisplay shapeless) {
                inputs = shapeless.ingredients();
            } else return of(null, "not_crafting");
            if (inputs.size() > 32) return of(null, "grid_limit");
            var ctx = SlotDisplayContext.fromLevel(mc().level);
            return of(grid(id, width, height, inputs, input -> {
                if (input instanceof SlotDisplay.Empty) return null;
                return input.resolve(ctx, SlotDisplay.ItemStackContentsFactory.INSTANCE).limit(65)
                    .map(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()).toList();
            }));
        });
    }

    static <T> Map<String, Object> grid(int id, int width, int height, List<T> inputs,
                                       Function<T, List<String>> resolve) {
        var grid = new LinkedHashMap<String, Object>();
        grid.put("Id", id);
        grid.put("Shaped", width > 0);
        if (width > 0) {
            grid.put("Width", width);
            grid.put("Height", height);
        }
        var slots = new ArrayList<Object>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            var row = new LinkedHashMap<String, Object>();
            row.put("Slot", i + 1);
            if (width > 0) {
                row.put("Row", i / width + 1);
                row.put("Column", i % width + 1);
            }
            var choices = resolve.apply(inputs.get(i));
            row.put("Empty", choices == null);
            if (choices != null && choices.size() > 64) {
                grid.put("Truncated", true);
                choices = choices.subList(0, 64);
            }
            row.put("Choices", choices == null ? List.of() : choices);
            slots.add(row);
        }
        grid.put("Slots", slots);
        return grid;
    }
}
