package dev.luancher.mod;

import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import party.iroiro.luajava.lua51.Lua51;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import static dev.luancher.mod.ClientReads.*;

/** Offline only. Mirror large lists with synthetic data, including the actual JNI table conversion. */
public final class ClientReadsChecks {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void invalid(Runnable fn) {
        try {
            fn.run();
            throw new AssertionError("Expected a validation failure");
        } catch (IllegalArgumentException | IllegalStateException expected) {}
    }

    private static void mappings(String owner, String... names) throws Exception {
        var type = Class.forName("net.minecraft." + owner, false, ClientReadsChecks.class.getClassLoader());
        for (String name : names) type.getDeclaredField(name);
    }

    private static void validate(Lua51 lua) throws Exception {
        mappings("client.multiplayer.ClientChunkCache", "storage");
        mappings("client.multiplayer.ClientChunkCache$Storage", "chunks");
        mappings("client.ClientRecipeBook", "known");
        mappings("client.gui.screens.ChatScreen", "commandSuggestions");
        mappings("client.gui.components.CommandSuggestions", "suggestions");
        mappings("client.gui.components.CommandSuggestions$SuggestionsList", "suggestionList", "offset", "current");

        var natives = new HashMap<String, LuaApi.Native>();
        ClientReads.register(natives);
        BookReads.register(natives);
        InterfaceReads.register(natives);
        check(natives.size() == 15);
        for (var entry : natives.entrySet()) {
            var result = entry.getValue().call(null, lua);
            if (result.length != 1 || result[0] != null) throw new AssertionError(entry.getKey());
        }

        var rows = List.of(1, 2, 3);
        check(Arrays.equals(page(0, 2, rows.iterator(), i -> i), new Object[]{List.of(1, 2), 2}));
        check(Arrays.equals(page(2, 2, rows.iterator(), i -> i), new Object[]{List.of(3), null}));
        check(Arrays.equals(page(10, 2, rows.iterator(), i -> i), new Object[]{List.of(), null}));
        var last = page(MAX_SCAN - 1, 1024, IntStream.rangeClosed(0, MAX_SCAN).iterator(), i -> i);
        check(Arrays.equals(last, new Object[]{List.of(MAX_SCAN - 1), null, "scan_limit"}));
        invalid(() -> page(-1, 1, rows.iterator(), i -> i));
        invalid(() -> page(0, 0, rows.iterator(), i -> i));
        invalid(() -> page(MAX_SCAN, 1, rows.iterator(), i -> i));
        invalid(() -> page(0, 1025, rows.iterator(), i -> i));
        var chunks = new AtomicReferenceArray<>(new Integer[]{null, -1, 7, null, 8});
        check(page(0, 2, loaded(chunks, i -> i > 0), i -> i)[0].equals(List.of(7, 8)));
        invalid(() -> loaded(new AtomicReferenceArray<>(MAX_SCAN + 1), i -> true));

        var requirements = List.of(List.of("a", "b"), List.of("c"));
        var detailed = new HashMap<String, Object>();
        BookReads.appendCriteria(detailed, requirements, key -> key.equals("a") ? Instant.ofEpochMilli(99) : null, false);
        check(detailed.get("Requirements").equals(requirements));
        var criteria = (Map<?, ?>) detailed.get("Criteria");
        check(criteria.get("a").equals(Map.of("Done", true, "ObtainedAt", 99L)));
        check(criteria.get("b").equals(Map.of("Done", false)));
        var first = new HashMap<String, Object>();
        var next = new HashMap<String, Object>();
        BookReads.appendCriteria(first, requirements, key -> key.equals("a") ? Instant.EPOCH : null, true);
        BookReads.appendCriteria(next, requirements, key -> key.equals("b") ? Instant.EPOCH : null, true);
        check(!first.equals(next) && !first.containsKey("Criteria") && !first.containsKey("Requirements"));
        BookReads.appendCriteria(detailed, List.of(Collections.nCopies(129, "item")), key -> null, false);
        check(Boolean.TRUE.equals(detailed.get("Truncated")));
        check(((List<?>) ((List<?>) detailed.get("Requirements")).getFirst()).size() == 128);

        var palette = InterfaceReads.palette();
        check(palette.size() == 256 && palette.getFirst() == 0L && palette.get(4) >>> 24 == 255);
        var pixels = new byte[16384];
        pixels[129] = -1;
        pixels[16383] = -128;
        var colors = InterfaceReads.colors(pixels);
        check(colors.get(129) == 255 && colors.getLast() == 128 && colors.getFirst() == 0);
        invalid(() -> InterfaceReads.colors(new byte[128]));
        var popup = IntStream.range(0, 220).mapToObj(i -> new Suggestion(new StringRange(2, 7), "text" + i)).toList();
        var summary = InterfaceReads.suggestions(popup, 217, 210, 14, true);
        check(summary.get("Selected").equals(218) && !summary.containsKey("Items"));
        var full = InterfaceReads.suggestions(popup, 217, 210, 14, false);
        var items = (List<?>) full.get("Items");
        check(items.size() == 128 && full.get("Truncated").equals(true));
        check(items.get(218 - (int) full.get("First")).equals(Map.of("Text", "text217", "Start", 2, "End", 7)));

        // Scrolling can move the popup independently of the highlighted result in both directions.
        var many = IntStream.range(0, 300).mapToObj(i -> new Suggestion(new StringRange(0, 1), "s" + i)).toList();
        for (int[] pair : new int[][]{{0,150}, {299,0}, {149,150}, {128,0}, {127,0}, {225,150}}) {
            var row = InterfaceReads.suggestions(many, pair[0], pair[1], 15, false);
            check(row.get("FirstVisible").equals(pair[1] + 1));
            if (pair[0] == 225) check(row.get("First").equals(151));
            LuaApi.pushValue(lua, row);
            lua.setGlobal("popup");
            lua.run("local p=popup; local index=p.Selected-p.First+1; "
                + "assert(#p.Items==128 and p.Items[index] and p.Items[index].Text=='s'..(p.Selected-1), "
                + "'selected suggestion missing at index '..index); popup=nil");
        }

        LuaApi.pushValue(lua, List.of(entityRow(7, "abc", "minecraft:cow"), chunkRow(-2, 5), colors, full));
        lua.setGlobal("data");
        lua.run("assert(data[1].Id==7 and data[1].UUID=='abc' and data[2].ChunkX==-2 and data[3][130]==255);"
            + "assert(data[4].Items[data[4].Selected-data[4].First+1].Text=='text217'); data=nil");
        System.out.println("PASS Java client reads: mappings, 15 no-world calls, bounds, stale chunks, criteria, palette, pixels, suggestions, JNI");
    }

    private static void measure(Lua51 lua, String label, int size, IntFunction<Object[]> read) {
        long[] first = new long[11], total = new long[11];
        for (int pass = -4; pass < total.length; pass++) {
            int offset = 0, count = 0;
            long start = System.nanoTime();
            while (true) {
                var page = read.apply(offset);
                count += ((List<?>) page[0]).size();
                LuaApi.pushValue(lua, page[0]);
                lua.pop(1);
                if (offset == 0 && pass >= 0) first[pass] = System.nanoTime() - start;
                if (page[1] == null) break;
                offset = (int) page[1];
            }
            if (pass >= 0) total[pass] = System.nanoTime() - start;
            check(count == size);
        }
        Arrays.sort(first);
        Arrays.sort(total);
        System.out.printf(Locale.ROOT, "%s (%d rows, 11 runs): median first 256 %.3f ms, full scan %.3f ms%n",
            label, size, first[5] / 1e6, total[5] / 1e6);
    }

    public static void main(String[] args) throws Exception {
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            validate(lua);
            var ids = IntStream.range(0, 16384).boxed().toList();
            var chunks = new AtomicReferenceArray<Integer>(16384);
            for (int i = 0; i < 8192; i++) chunks.set(i * 2, i);
            measure(lua, "Entity index", ids.size(), start -> page(start, 256, ids.iterator(),
                i -> entityRow(i, new UUID(0, i).toString(), "minecraft:cow")));
            measure(lua, "Loaded chunks", 8192, start -> page(start, 256, loaded(chunks, i -> chunks.get(2 * i) == i),
                i -> chunkRow(i % 128 - 64, i / 128 - 32)));
        }
    }
}
