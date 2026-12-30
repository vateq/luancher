package dev.luancher.mod;

import dev.luancher.mod.mixin.ChatComponentAccessor;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Private per-execution baselines. Only sampled for live listeners, never alter packet capture filters. */
final class ChangeReads {
    private ChangeReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        var chat = new History();
        var advancements = new Delta();
        var recipes = new Delta();
        n.put("chatDeletions", (sc, l) -> {
            if (l.toBoolean(1) || absent()) { chat.clear(); return NONE; }
            var messages = ((ChatComponentAccessor) mc().gui.hud.getChat()).luancher$allMessages();
            return chat.sample(mc().level, messages);
        });
        n.put("advancementChanges", (sc, l) -> {
            if (l.toBoolean(1) || absent()) { advancements.clear(); return NONE; }
            var client = mc().player.connection.getAdvancements();
            var progress = client.progress();
            return advancements.sample(mc().level, client.tree().nodes(), node -> node.holder().id(),
                node -> progress.get(node.holder()), Object::toString);
        });
        n.put("recipeChanges", (sc, l) -> {
            if (l.toBoolean(1) || absent()) { recipes.clear(); return NONE; }
            var book = mc().player.getRecipeBook();
            // The client replaces this list on every rebuild. Settings and highlight changes do not replace recipes.
            if (recipes.unchanged(mc().level, book.getCollections())) return NONE;
            var known = (Map<?, ?>) field(ClientRecipeBook.class, book, "known");
            return recipes.sample(mc().level, known.entrySet(), Map.Entry::getKey, Map.Entry::getValue,
                key -> ((RecipeDisplayId) key).index());
        });
    }

    static final class Delta {
        private static final class Value {
            Object data;
            long seen;
        }
        private Map<Object, Value> previous = new HashMap<>();
        private WeakReference<Object> world, revision;
        private long sample;

        void clear() {
            previous = new HashMap<>();
            world = revision = null;
        }

        boolean unchanged(Object level, Object current) {
            if (world != null && world.get() == level && revision != null && revision.get() == current) return true;
            revision = new WeakReference<>(current);
            return false;
        }

        // ClientAdvancements replaces the progress object on each server update, including revoked criteria.
        <T> Object[] sample(Object level, Iterable<T> rows, Function<T, ?> key, Function<T, ?> value,
                            Function<Object, ?> encode) {
            boolean baseline = world == null || world.get() != level;
            if (baseline) {
                previous.clear();
                world = new WeakReference<>(level);
            }
            sample++;
            var added = new ArrayList<Object>();
            var removed = new ArrayList<Object>();
            var updated = new ArrayList<Object>();
            int changes = 0, count = 0;
            boolean overflow = false;
            for (var row : rows) {
                if (count++ == MAX_SCAN) { overflow = true; break; }
                var id = key.apply(row);
                var data = value.apply(row);
                var stored = previous.get(id);
                boolean fresh = stored == null;
                if (fresh) {
                    stored = new Value();
                    previous.put(id, stored);
                }
                if (!baseline && (fresh || !Objects.equals(stored.data, data)) && ++changes <= 256)
                    (fresh ? added : updated).add(encode.apply(id));
                stored.data = data;
                stored.seen = sample;
            }
            // The common case needs no second scan and creates no per-row objects.
            if (previous.size() == Math.min(count, MAX_SCAN) && changes == 0) return NONE;
            var iterator = previous.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getValue().seen == sample) continue;
                // A missing row beyond the scan limit is not evidence that the server removed it.
                if (!overflow && ++changes <= 256) removed.add(encode.apply(entry.getKey()));
                iterator.remove();
            }
            if (changes == 0) return NONE;
            return of(Map.of("Added", added, "Updated", updated, "Removed", removed, "Truncated", overflow || changes > 256));
        }
    }

    static final class History {
        private WeakReference<Object> world;
        private List<GuiMessage> previous = List.of();
        private Object marker;

        void clear() { previous = List.of(); world = null; }

        Object[] sample(Object level, List<GuiMessage> all) {
            if (marker == null) marker = field(ChatComponent.class, null, "DELETED_CHAT_MESSAGE");
            var current = all.subList(0, Math.min(1000, all.size()));
            if (world == null || world.get() != level) {
                previous = List.copyOf(current);
                world = new WeakReference<>(level);
                return NONE;
            }
            if (current.size() == previous.size() && same(current, previous)) return NONE;
            var deleted = deleted(previous, current, marker);
            previous = List.copyOf(current);
            return deleted.isEmpty() ? NONE : of(deleted);
        }

        private static boolean same(List<?> current, List<?> before) {
            for (int i = 0; i < current.size(); i++) if (current.get(i) != before.get(i)) return false;
            return true;
        }

        // Vanilla replaces a signed line in place after its display delay. Anchor on an unchanged line
        // to account for simultaneous insertions at the front and evictions from the back.
        static List<Object> deleted(List<GuiMessage> before, List<GuiMessage> after, Object marker) {
            var result = new ArrayList<>();
            if (before.isEmpty() || after.isEmpty()) return result;
            var index = new IdentityHashMap<GuiMessage, Integer>();
            for (int i = 0; i < before.size(); i++) index.put(before.get(i), i);
            int shift = after.size() - before.size();
            for (int i = 0; i < after.size(); i++) {
                Integer old = index.get(after.get(i));
                if (old != null) { shift = i - old; break; }
            }
            if (shift < 0) return result;
            for (int i = 0; i < before.size() && i + shift < after.size(); i++) {
                var old = before.get(i);
                var line = after.get(i + shift);
                if (line.content() != marker || old.signature() == null || line.addedTime() != old.addedTime()
                        || index.containsKey(line)) continue;
                result.add(Map.of("Id", Base64.getEncoder().encodeToString(old.signature().bytes()),
                    "AddedTick", old.addedTime(), "Text", old.content().getString(1024)));
            }
            return result;
        }
    }
}
