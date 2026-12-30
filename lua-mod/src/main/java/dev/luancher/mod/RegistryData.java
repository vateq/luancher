package dev.luancher.mod;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static dev.luancher.mod.LuaApi.*;

/** Reads use the current registry access and never cache holders across connections. */
final class RegistryData {
    private RegistryData() {}

    static void register(Map<String, LuaApi.Native> n) {
        // registryTags(kind,id) returns the sorted names of all tags of this entry in the current world.
        n.put("registryTags", (sc, l) -> tags(str(l, 1), str(l, 2), false));
        // registryMembers(kind,tag) returns sorted entry IDs or nil for an unknown tag.
        n.put("registryMembers", (sc, l) -> tags(str(l, 1), str(l, 2), true));
        // itemComponents(slot) returns all effective component values, including defaults and a list of unavailable IDs.
        n.put("itemComponents", (sc, l) -> {
            int slot = slot(l, 1);
            if (mc().player == null) return NIL;
            var stack = mc().player.getInventory().getItem(slot);
            if (stack.isEmpty()) return NIL;
            var values = new LinkedHashMap<String, Object>();
            var missing = new ArrayList<String>();
            var ops = mc().player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            for (var c : stack.getComponents()) {
                var id = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(c.type()).toString();
                if (c.type().isTransient()) { missing.add(id); continue; }
                var result = c.encodeValue(ops).result();
                if (result.isPresent()) values.put(id, NbtApi.toLua(result.get()));
                else missing.add(id);
            }
            return of(values, missing);
        });
        // itemCompare(a,b) returns equal item type, equal type and components, and equal stack including count.
        n.put("itemCompare", (sc, l) -> {
            int first = slot(l, 1), second = slot(l, 2);
            if (mc().player == null) return NIL;
            var inv = mc().player.getInventory();
            var a = inv.getItem(first);
            var b = inv.getItem(second);
            boolean same = ItemStack.isSameItemSameComponents(a, b);
            return of(ItemStack.isSameItem(a, b), same, same && a.getCount() == b.getCount());
        });
    }

    private static int slot(Lua l, int index) {
        double value = l.toNumber(index);
        if (!l.isNumber(index) || value != (int) value) throw new IllegalArgumentException("Expected an inventory slot from 1 to 41");
        return ServicesApi.slotIndex((int) value);
    }

    static Identifier identifier(String name) {
        var id = Identifier.tryParse(name);
        if (id == null || id.getPath().isEmpty()) throw new IllegalArgumentException("Expected a registry ID such as minecraft:stone");
        return id;
    }

    private static Object[] tags(String kind, String name, boolean members) {
        var id = identifier(members && name.startsWith("#") ? name.substring(1) : name);
        if (mc().level == null) return of(null, "no_world");
        var access = mc().level.registryAccess();
        Registry<?> registry = switch (kind.toLowerCase(Locale.ROOT)) {
            case "block" -> access.lookupOrThrow(Registries.BLOCK);
            case "item" -> access.lookupOrThrow(Registries.ITEM);
            case "fluid" -> access.lookupOrThrow(Registries.FLUID);
            case "entity" -> access.lookupOrThrow(Registries.ENTITY_TYPE);
            default -> throw new IllegalArgumentException("Expected Block, Item, Fluid or Entity");
        };
        return query(registry, id, members);
    }

    private static <T> Object[] query(Registry<T> registry, Identifier id, boolean members) {
        if (members) {
            var tag = registry.get(TagKey.create(registry.key(), id)).orElse(null);
            if (tag == null) return of(null, "unknown_tag");
            if (tag.size() > 32768) throw new IllegalArgumentException("Tag exceeds 32768 entries");
            return of(tag.stream().map(h -> registry.getKey(h.value()).toString()).sorted().toList());
        }
        var holder = registry.get(id).orElse(null);
        return holder == null ? of(null, "unknown_id") : of(holder.tags().map(t -> t.location().toString()).sorted().toList());
    }
}
