package dev.luancher.mod;

import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Only the server-supplied displays, requirements and progress already held by this client. */
final class BookReads {
    private BookReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("recipeBook", (sc, l) -> {
            if (absent()) return NIL;
            var book = mc().player.getRecipeBook();
            var ctx = SlotDisplayContext.fromLevel(mc().level);
            return page(l, 128, known(book).values().iterator(), entry -> recipe(book, entry, ctx, false));
        });
        n.put("recipeDetails", (sc, l) -> {
            if (absent()) return NIL;
            var book = mc().player.getRecipeBook();
            var entry = known(book).get(new RecipeDisplayId(integer(l, 1, 0, Integer.MAX_VALUE)));
            if (entry == null) return of(null, "unknown_recipe");
            return of(recipe(book, entry, SlotDisplayContext.fromLevel(mc().level), true));
        });
        n.put("recipeBookState", (sc, l) -> {
            if (absent()) return NIL;
            var book = mc().player.getRecipeBook();
            var settings = new LinkedHashMap<String, Object>();
            for (var type : RecipeBookType.values())
                settings.put(type.name(), Map.of("Open", book.isOpen(type), "Filtering", book.isFiltering(type)));
            // ClientRecipeBook replaces allCollections when rebuilding its display groups.
            return of(Map.of("Count", known(book).size(), "Revision", System.identityHashCode(book.getCollections()),
                "Settings", settings));
        });
        n.put("advancements", (sc, l) -> {
            if (absent()) return NIL;
            var client = mc().player.connection.getAdvancements();
            var progress = client.progress();
            return page(l, 128, client.tree().nodes().iterator(),
                node -> advancement(node, progress.get(node.holder()), false, false));
        });
        n.put("advancement", (sc, l) -> {
            if (absent()) return NIL;
            var client = mc().player.connection.getAdvancements();
            var node = client.tree().get(RegistryData.identifier(str(l, 1)));
            if (node == null) return of(null, "unknown_advancement");
            return of(advancement(node, client.progress().get(node.holder()), true, l.toBoolean(2)));
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<RecipeDisplayId, RecipeDisplayEntry> known(ClientRecipeBook book) {
        return (Map<RecipeDisplayId, RecipeDisplayEntry>) field(ClientRecipeBook.class, book, "known");
    }

    // Resolve only the requested alternatives. A tag can contain thousands of entries.
    private static final DisplayContentsFactory.ForStacks<String> ITEM_IDS = new DisplayContentsFactory.ForStacks<>() {
        @Override public String forStack(Holder<Item> item) { return BuiltInRegistries.ITEM.getKey(item.value()).toString(); }
        @Override public String forStack(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }
    };

    private static Map<String, Object> recipe(ClientRecipeBook book, RecipeDisplayEntry entry, ContextMap ctx, boolean details) {
        var row = new LinkedHashMap<String, Object>();
        row.put("Id", entry.id().index());
        row.put("Highlighted", book.willHighlight(entry.id()));
        row.put("Type", String.valueOf(BuiltInRegistries.RECIPE_DISPLAY.getKey(entry.display().type())));
        row.put("Category", String.valueOf(BuiltInRegistries.RECIPE_BOOK_CATEGORY.getKey(entry.category())));
        entry.group().ifPresent(group -> row.put("Group", group));
        var result = entry.display().result().resolveForFirstStack(ctx);
        if (!result.isEmpty()) {
            row.put("Result", BuiltInRegistries.ITEM.getKey(result.getItem()).toString());
            row.put("Name", result.getHoverName().getString(256));
            row.put("Count", result.getCount());
        }
        if (!details) return row;
        var station = entry.display().craftingStation().resolveForFirstStack(ctx);
        if (!station.isEmpty()) row.put("Station", BuiltInRegistries.ITEM.getKey(station.getItem()).toString());
        if (entry.display() instanceof ShapedCraftingRecipeDisplay shaped) {
            row.put("Width", shaped.width());
            row.put("Height", shaped.height());
        } else if (entry.display() instanceof FurnaceRecipeDisplay furnace) {
            row.put("Duration", furnace.duration());
            row.put("Experience", furnace.experience());
        }
        // Requirements describe alternatives for each input, not a shaped grid.
        entry.craftingRequirements().ifPresent(inputs -> {
            var groups = new ArrayList<List<String>>();
            for (var ingredient : inputs) {
                if (groups.size() == 32) { row.put("Truncated", true); break; }
                var choices = ingredient.display().resolve(ctx, ITEM_IDS).limit(65).toList();
                if (choices.size() > 64) row.put("Truncated", true);
                groups.add(choices.subList(0, Math.min(64, choices.size())));
            }
            row.put("Ingredients", groups);
        });
        return row;
    }

    private static Map<String, Object> advancement(AdvancementNode node, AdvancementProgress progress,
                                                    boolean details, boolean brief) {
        var row = new LinkedHashMap<String, Object>();
        var value = node.advancement();
        row.put("Id", node.holder().id().toString());
        row.put("Done", progress != null && progress.isDone());
        row.put("Progress", progress == null ? 0f : progress.getPercent());
        if (!brief) {
            value.parent().ifPresent(parent -> row.put("Parent", parent.toString()));
            value.display().ifPresent(display -> {
                row.put("Title", display.title().getString(256));
                row.put("Hidden", display.hidden());
                if (details) row.put("Description", display.description().getString(1024));
            });
        }
        if (!details) return row;
        appendCriteria(row, value.requirements().requirements(), key -> {
            var state = progress == null ? null : progress.getCriterion(key);
            return state == null ? null : state.getObtained();
        }, brief);
        return row;
    }

    // The network form omits criterion triggers. Requirement groups retain their names.
    static void appendCriteria(Map<String, Object> row, List<List<String>> requirements,
                               Function<String, Instant> obtained, boolean brief) {
        var groups = brief ? null : new ArrayList<List<String>>();
        var criteria = brief ? null : new LinkedHashMap<String, Object>();
        int count = 0, revision = 1;
        outer: for (int i = 0; i < requirements.size(); i++) {
            if (i == 128) { row.put("Truncated", true); break; }
            var names = brief ? null : new ArrayList<String>();
            if (!brief) groups.add(names);
            for (String key : requirements.get(i)) {
                if (++count > 128 || key.length() > 256 || key.indexOf(0) >= 0) {
                    row.put("Truncated", true);
                    break outer;
                }
                var time = obtained.apply(key);
                if (brief) {
                    revision = 31 * revision + key.hashCode();
                    revision = 31 * revision + (time == null ? 0 : 1 + time.hashCode());
                } else {
                    names.add(key);
                    criteria.put(key, time == null ? Map.of("Done", false)
                        : Map.of("Done", true, "ObtainedAt", time.toEpochMilli()));
                }
            }
        }
        if (brief) row.put("Revision", revision);
        else {
            row.put("Requirements", groups);
            row.put("Criteria", criteria);
        }
    }
}
