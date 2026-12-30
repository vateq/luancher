package dev.luancher.mod;

import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Reads existing map pixels and visible completions without requesting data from the server. */
final class InterfaceReads {
    private InterfaceReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("mapData", (sc, l) -> {
            if (absent()) return NIL;
            var player = mc().player;
            var stack = l.isNoneOrNil(1) ? player.getMainHandItem()
                : player.getInventory().getItem(ServicesApi.slotIndex(integer(l, 1, 1, 41)));
            var id = stack.get(DataComponents.MAP_ID);
            if (id == null) return of(null, "not_map");
            var map = mc().level.getMapData(id);
            if (map == null) return of(null, "unavailable");
            boolean brief = l.toBoolean(2);
            var row = new LinkedHashMap<String, Object>();
            row.put("Id", id.id());
            row.put("Scale", (int) map.scale);
            row.put("Locked", map.locked);
            var icons = new ArrayList<Object>();
            int count = 0, hash = Arrays.hashCode(map.colors);
            for (var icon : map.getDecorations()) {
                if (count++ == 256) { row.put("Truncated", true); break; }
                hash = 31 * hash + icon.hashCode();
                if (brief) continue;
                var entry = new LinkedHashMap<String, Object>();
                icon.type().unwrapKey().ifPresent(key -> entry.put("Type", key.identifier().toString()));
                entry.put("Sprite", icon.getSpriteLocation().toString());
                entry.put("X", (int) icon.x());
                entry.put("Y", (int) icon.y());
                entry.put("Rotation", (int) icon.rot());
                icon.name().ifPresent(name -> entry.put("Name", name.getString(256)));
                icons.add(entry);
            }
            row.put("Revision", hash);
            if (!brief) {
                row.put("Decorations", icons);
                row.put("Colors", colors(map.colors));
                row.put("Palette", palette());
            }
            return of(row);
        });
        n.put("commandSuggestions", (sc, l) -> {
            if (absent() || !(mc().gui.screen() instanceof ChatScreen chat)) return NIL;
            var commands = (CommandSuggestions) field(ChatScreen.class, chat, "commandSuggestions");
            if (commands == null || !commands.isVisible()) return NIL;
            var popup = field(CommandSuggestions.class, commands, "suggestions");
            var entries = (List<?>) field(popup.getClass(), popup, "suggestionList");
            int selected = (int) field(popup.getClass(), popup, "current");
            int offset = (int) field(popup.getClass(), popup, "offset");
            return of(suggestions(entries, selected, offset, System.identityHashCode(popup), l.toBoolean(1)));
        });
    }

    static List<Long> palette() { return Palette.ARGB; }

    private static final class Palette {
        static final List<Long> ARGB = IntStream.range(0, 256)
            .mapToObj(i -> Integer.toUnsignedLong(MapColor.getColorFromPackedId(i))).toList();
    }

    static List<Integer> colors(byte[] pixels) {
        if (pixels.length != 128 * 128) throw new IllegalArgumentException("Expected a 128 by 128 map");
        var data = new ArrayList<Integer>(pixels.length);
        for (byte pixel : pixels) data.add(Byte.toUnsignedInt(pixel));
        return data;
    }

    static Map<String, Object> suggestions(List<?> entries, int selected, int offset, int revision, boolean brief) {
        var row = new LinkedHashMap<String, Object>();
        row.put("Count", entries.size());
        row.put("Selected", selected + 1);
        row.put("FirstVisible", offset + 1);
        row.put("Revision", revision);
        if (!brief) {
            var items = new ArrayList<Object>();
            final int limit = 128;
            int lastStart = Math.max(0, entries.size() - limit);
            int start = Math.clamp(offset, 0, lastStart);
            // Scrolling only moves the viewport. Keep it when possible, otherwise center the selected row.
            if (selected >= 0 && selected < entries.size() && (selected < start || selected - start >= limit))
                start = Math.clamp(selected - limit / 2, 0, lastStart);
            row.put("First", start + 1);
            if (entries.size() > limit) row.put("Truncated", true);
            for (int i = start; i < entries.size() && items.size() < limit; i++) {
                var value = (Suggestion) entries.get(i);
                var item = new LinkedHashMap<String, Object>();
                item.put("Text", clipped(value.getText(), 1024));
                item.put("Start", value.getRange().getStart());
                item.put("End", value.getRange().getEnd());
                if (value.getTooltip() != null) item.put("Tooltip", clipped(value.getTooltip().getString(), 512));
                items.add(item);
            }
            row.put("Items", items);
        }
        return row;
    }

    private static String clipped(String value, int max) {
        if (value.length() <= max) return value;
        return value.substring(0, Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max);
    }
}
