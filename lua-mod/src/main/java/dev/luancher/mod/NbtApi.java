package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/** ItemService.GetNbt / SetNbt: an item as NBT (the same text /give and /data use), and changing it in creative. */
final class NbtApi {
    private NbtApi() {}

    static Tag encode(ItemStack stack) {
        var ops = Minecraft.getInstance().player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        return ItemStack.CODEC.encodeStart(ops, stack).getOrThrow(e -> new IllegalStateException("NBT: " + e));
    }

    static ItemStack decode(String snbt) {
        CompoundTag tag;
        try { tag = TagParser.parseCompoundFully(snbt); }
        catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) { throw new IllegalArgumentException("NBT: " + e.getMessage()); }
        var ops = Minecraft.getInstance().player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        return ItemStack.CODEC.parse(ops, tag).getOrThrow(e -> new IllegalArgumentException("NBT: " + e));
    }

    /** Tag to Lua values: compounds -> tables, lists -> arrays, numbers, strings. */
    static Object toLua(Tag t) {
        if (t instanceof CompoundTag c) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (String k : c.keySet()) m.put(k, toLua(c.get(k)));
            return m;
        }
        if (t instanceof CollectionTag list) {
            List<Object> out = new ArrayList<>();
            for (Tag x : list) out.add(toLua(x));
            return out;
        }
        if (t instanceof NumericTag n) return n.box();
        if (t instanceof StringTag(String value)) return value;
        return t.toString();
    }

    private static ItemStack slotStack(LocalPlayer p, int luaSlot) {
        return p.getInventory().getItem(ServicesApi.slotIndex(luaSlot));
    }

    static void register(Map<String, LuaApi.Native> n) {
        // itemNbt(slot, asTable): the item in that slot as SNBT text (or a table), nil for an empty slot
        n.put("itemNbt", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            ItemStack s = slotStack(p, (int) l.toNumber(1));
            if (s.isEmpty()) return NIL;
            Tag t = encode(s);
            return l.toBoolean(2) ? of(toLua(t)) : of(t.toString());
        });
        n.put("heldNbt", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            ItemStack s = p.getMainHandItem();
            if (s.isEmpty()) return NIL;
            Tag t = encode(s);
            return l.toBoolean(1) ? of(toLua(t)) : of(t.toString());
        });
        // nbtCheck(snbt): parses it as an item; returns id, count (or an error)
        n.put("nbtCheck", (sc, l) -> {
            ItemStack s = decode(str(l, 1));
            return of(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), (double) s.getCount());
        });
        // itemSetNbt(slot, snbt): puts that item into the slot. Only in creative (the server takes it from creative mode).
        n.put("itemSetNbt", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            int inv = ServicesApi.slotIndex((int) l.toNumber(1));
            ItemStack s = decode(str(l, 2));
            if (!p.hasInfiniteMaterials()) return of(false, "Changing item NBT needs creative mode");
            p.getInventory().setItem(inv, s);
            Minecraft.getInstance().gameMode.handleCreativeModeItemAdd(s, ServicesApi.menuSlot(inv));
            return of(true);
        });
    }
}
