package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * ItemService.GetItemData / EditItem: reads and changes everything about an item (name, lore, enchantments,
 * durability, any data component), like the item editor plugins. Changing an item needs creative mode, or a
 * singleplayer world (then the change is made in the world's server directly).
 */
final class ItemEditor {
    private ItemEditor() {}

    private static final Gson GSON = new Gson();

    static void register(Map<String, LuaApi.Native> n) {
        // itemEditGet(slot) -> data table, or nil for an empty slot
        n.put("itemEditGet", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            ItemStack s = p.getInventory().getItem(ServicesApi.slotIndex((int) l.toNumber(1)));
            return s.isEmpty() ? NIL : of(describe(s, registries()));
        });
        // itemEditSet(slot, changesJson) -> where it was applied ("creative" or "singleplayer")
        n.put("itemEditSet", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            int slot = ServicesApi.slotIndex((int) l.toNumber(1));
            JsonObject ch = GSON.fromJson(str(l, 2), JsonObject.class);
            ItemStack s = build(p.getInventory().getItem(slot), ch == null ? new JsonObject() : ch, registries());
            return of(apply(p, slot, s));
        });
        // itemEditGive(giveString, slot?) -> puts an item made from "/give" syntax in a slot (default: the selected one)
        n.put("itemEditGive", (sc, l) -> {
            LocalPlayer p = LuaApi.player();
            int slot = l.isNoneOrNil(2) ? p.getInventory().getSelectedSlot() : ServicesApi.slotIndex((int) l.toNumber(2));
            ItemStack s = parse(str(l, 1), registries());
            return of(apply(p, slot, s));
        });
        // itemEditEnchantments() -> every enchantment id
        n.put("itemEditEnchantments", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            registries().lookupOrThrow(Registries.ENCHANTMENT).listElementIds().forEach(k -> out.add(k.identifier().toString()));
            out.sort(null);
            return of(out);
        });
        n.put("itemEditCanEdit", (sc, l) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return of(false, "not in a world");
            if (mc.player.isCreative()) return of(true, "creative");
            if (mc.hasSingleplayerServer()) return of(true, "singleplayer");
            return of(false, "needs creative mode on a server");
        });
    }

    static HolderLookup.Provider registries() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) throw new IllegalStateException("Not in a world");
        return mc.level.registryAccess();
    }

    // ------------------------------------------------------------------ reading

    static Map<String, Object> describe(ItemStack s, HolderLookup.Provider ra) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        m.put("count", s.getCount());
        m.put("maxStack", s.getMaxStackSize());
        Component name = s.get(DataComponents.CUSTOM_NAME);
        m.put("name", name == null ? "" : toLegacy(name));
        m.put("displayName", s.getHoverName().getString());
        List<Object> lore = new ArrayList<>();
        ItemLore il = s.get(DataComponents.LORE);
        if (il != null) for (Component c : il.lines()) lore.add(toLegacy(c));
        m.put("lore", lore);
        m.put("enchantments", enchantList(s.get(DataComponents.ENCHANTMENTS)));
        m.put("storedEnchantments", enchantList(s.get(DataComponents.STORED_ENCHANTMENTS)));
        if (s.isDamageableItem()) {
            m.put("damage", s.getDamageValue());
            m.put("maxDamage", s.getMaxDamage());
        }
        m.put("unbreakable", s.has(DataComponents.UNBREAKABLE));
        Boolean glint = s.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        if (glint != null) m.put("glint", glint);
        m.put("rarity", s.getRarity().name().toLowerCase(java.util.Locale.ROOT));
        Map<String, Object> comps = new LinkedHashMap<>();
        DataComponentPatch.SplitResult split = s.getComponentsPatch().split();
        var ops = ra.createSerializationContext(NbtOps.INSTANCE);
        for (TypedDataComponent<?> c : split.added()) {
            String key = String.valueOf(BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(c.type()));
            comps.put(key, encode(c, ops));
        }
        for (DataComponentType<?> t : split.removed()) comps.put("!" + BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(t), "");
        m.put("components", comps);
        m.put("give", giveString(s, ra));
        return m;
    }

    private static List<Object> enchantList(ItemEnchantments e) {
        List<Object> out = new ArrayList<>();
        if (e == null) return out;
        for (var entry : e.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", entry.getKey().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
            m.put("level", entry.getIntValue());
            out.add(m);
        }
        return out;
    }

    private static <T> String encode(TypedDataComponent<T> c, net.minecraft.resources.RegistryOps<Tag> ops) {
        try {
            return c.type().codecOrThrow().encodeStart(ops, c.value()).getOrThrow().toString();
        } catch (Exception e) {
            return "?";
        }
    }

    /** The item in /give syntax: id[component=value,...] (the count is not part of it). */
    static String giveString(ItemStack s, HolderLookup.Provider ra) {
        StringBuilder sb = new StringBuilder(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        DataComponentPatch.SplitResult split = s.getComponentsPatch().split();
        List<String> parts = new ArrayList<>();
        var ops = ra.createSerializationContext(NbtOps.INSTANCE);
        for (TypedDataComponent<?> c : split.added()) {
            String v = encode(c, ops);
            if (!v.equals("?")) parts.add(BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(c.type()) + "=" + v);
        }
        for (DataComponentType<?> t : split.removed()) parts.add("!" + BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(t));
        if (!parts.isEmpty()) sb.append('[').append(String.join(",", parts)).append(']');
        return sb.toString();
    }

    private static final String CODES = "0123456789abcdefklmnor";
    private static final net.minecraft.ChatFormatting[] FORMATS = {
        net.minecraft.ChatFormatting.BLACK, net.minecraft.ChatFormatting.DARK_BLUE, net.minecraft.ChatFormatting.DARK_GREEN,
        net.minecraft.ChatFormatting.DARK_AQUA, net.minecraft.ChatFormatting.DARK_RED, net.minecraft.ChatFormatting.DARK_PURPLE,
        net.minecraft.ChatFormatting.GOLD, net.minecraft.ChatFormatting.GRAY, net.minecraft.ChatFormatting.DARK_GRAY,
        net.minecraft.ChatFormatting.BLUE, net.minecraft.ChatFormatting.GREEN, net.minecraft.ChatFormatting.AQUA,
        net.minecraft.ChatFormatting.RED, net.minecraft.ChatFormatting.LIGHT_PURPLE, net.minecraft.ChatFormatting.YELLOW,
        net.minecraft.ChatFormatting.WHITE, net.minecraft.ChatFormatting.OBFUSCATED, net.minecraft.ChatFormatting.BOLD,
        net.minecraft.ChatFormatting.STRIKETHROUGH, net.minecraft.ChatFormatting.UNDERLINE, net.minecraft.ChatFormatting.ITALIC,
        net.minecraft.ChatFormatting.RESET};

    /** Text with its colours as & codes (&c red, &l bold...), like the item editor plugins. */
    static String toLegacy(Component c) {
        StringBuilder sb = new StringBuilder();
        c.visit((style, text) -> {
            if (text.isEmpty()) return java.util.Optional.empty();
            if (style.getColor() != null) {
                int legacy = -1;
                for (int i = 0; i < 16; i++) if (style.getColor().equals(net.minecraft.network.chat.TextColor.fromLegacyFormat(FORMATS[i]))) legacy = i;
                if (legacy >= 0) sb.append('&').append(CODES.charAt(legacy));
                else sb.append("&#").append(String.format("%06X", style.getColor().getValue()));
            }
            if (style.isBold()) sb.append("&l");
            if (style.isItalic()) sb.append("&o");
            if (style.isUnderlined()) sb.append("&n");
            if (style.isStrikethrough()) sb.append("&m");
            if (style.isObfuscated()) sb.append("&k");
            sb.append(text);
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return sb.toString();
    }

    /** & codes (and &#RRGGBB) to a Component. Not italic unless &o is used, like plugin item names. */
    static Component fromLegacy(String s) {
        net.minecraft.network.chat.MutableComponent out = Component.empty();
        net.minecraft.network.chat.Style style = net.minecraft.network.chat.Style.EMPTY.withItalic(false);
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch == '&' || ch == '§') && i + 1 < s.length()) {
                char code = Character.toLowerCase(s.charAt(i + 1));
                if (code == '#' && i + 7 < s.length() + 0 && s.substring(i + 2, Math.min(s.length(), i + 8)).matches("[0-9a-fA-F]{6}")) {
                    if (run.length() > 0) { out.append(Component.literal(run.toString()).setStyle(style)); run.setLength(0); }
                    style = net.minecraft.network.chat.Style.EMPTY.withItalic(false).withColor(Integer.parseInt(s.substring(i + 2, i + 8), 16));
                    i += 7;
                    continue;
                }
                int ci = CODES.indexOf(code);
                net.minecraft.ChatFormatting f = ci < 0 ? null : FORMATS[ci];
                if (f != null) {
                    if (run.length() > 0) { out.append(Component.literal(run.toString()).setStyle(style)); run.setLength(0); }
                    if (f == net.minecraft.ChatFormatting.RESET) style = net.minecraft.network.chat.Style.EMPTY.withItalic(false);
                    else if (ci < 16) style = net.minecraft.network.chat.Style.EMPTY.withItalic(false).withColor(f);
                    else style = style.applyFormat(f);
                    i++;
                    continue;
                }
            }
            run.append(ch);
        }
        if (run.length() > 0) out.append(Component.literal(run.toString()).setStyle(style));
        return out;
    }

    // ------------------------------------------------------------------ changing

    static ItemStack parse(String give, HolderLookup.Provider ra) {
        String g = give.trim();
        if (g.startsWith("/")) g = g.substring(1);
        if (g.startsWith("give ")) {   // "/give @s id[...] 5"
            String[] parts = g.split(" ", 3);
            g = parts.length > 2 ? parts[2] : "";
        }
        int count = 1;
        int lastSpace = g.lastIndexOf(' ');
        int bracket = g.lastIndexOf(']');
        if (lastSpace > bracket && g.substring(lastSpace + 1).matches("\\d+")) {
            count = Integer.parseInt(g.substring(lastSpace + 1));
            g = g.substring(0, lastSpace);
        }
        try {
            ItemInput in = new ItemParser(ra).parse(new StringReader(g));
            ItemStack s = new ItemStack(in.item(), 1, in.components());
            s.setCount(Math.max(1, Math.min(99, count)));
            return s;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException("Item: " + e.getMessage());
        }
    }

    static ItemStack build(ItemStack base, JsonObject ch, HolderLookup.Provider ra) {
        ItemStack s;
        if (ch.has("give")) s = parse(ch.get("give").getAsString(), ra);
        else if (ch.has("id")) {
            s = ServicesApi.stack(ch.get("id").getAsString(), base.isEmpty() ? 1 : base.getCount());
            if (!base.isEmpty()) s.applyComponents(base.getComponentsPatch());
        } else {
            if (base.isEmpty()) throw new IllegalArgumentException("EditItem: the slot is empty (give an Id to make an item)");
            s = base.copy();
        }
        if (ch.has("count")) s.setCount(Math.max(1, Math.min(99, ch.get("count").getAsInt())));
        if (ch.has("name")) {
            String name = ch.get("name").isJsonNull() ? "" : ch.get("name").getAsString();
            if (name.isEmpty()) s.remove(DataComponents.CUSTOM_NAME); else s.set(DataComponents.CUSTOM_NAME, fromLegacy(name));
        }
        if (ch.has("lore")) {
            List<Component> lines = new ArrayList<>();
            if (ch.get("lore").isJsonArray()) for (JsonElement e : ch.getAsJsonArray("lore")) lines.add(fromLegacy(e.getAsString()));
            if (lines.isEmpty()) s.remove(DataComponents.LORE); else s.set(DataComponents.LORE, new ItemLore(lines));
        }
        if (ch.has("enchantments")) s.set(DataComponents.ENCHANTMENTS, enchants(ch.get("enchantments"), ra));
        if (ch.has("storedEnchantments")) s.set(DataComponents.STORED_ENCHANTMENTS, enchants(ch.get("storedEnchantments"), ra));
        if (ch.has("damage") && s.isDamageableItem()) s.setDamageValue(Math.max(0, Math.min(s.getMaxDamage() - 1, ch.get("damage").getAsInt())));
        if (ch.has("unbreakable")) {
            if (ch.get("unbreakable").getAsBoolean()) s.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
            else s.remove(DataComponents.UNBREAKABLE);
        }
        if (ch.has("glint")) {
            JsonElement g = ch.get("glint");
            if (g.isJsonNull() || (g.isJsonPrimitive() && g.getAsJsonPrimitive().isString())) s.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            else s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, g.getAsBoolean());
        }
        if (ch.has("components") && ch.get("components").isJsonObject()) {
            // {"minecraft:max_stack_size": "64", "!minecraft:food": ""}: values in /give syntax
            StringBuilder sb = new StringBuilder(BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).append('[');
            boolean first = true;
            for (var e : ch.getAsJsonObject("components").entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(e.getKey());
                if (!e.getKey().startsWith("!")) sb.append('=').append(e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : e.getValue().toString());
            }
            sb.append(']');
            ItemStack extra = parse(sb.toString(), ra);
            s.applyComponents(extra.getComponentsPatch());
        }
        return s;
    }

    private static ItemEnchantments enchants(JsonElement list, HolderLookup.Provider ra) {
        ItemEnchantments.Mutable m = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        var reg = ra.lookupOrThrow(Registries.ENCHANTMENT);
        if (list != null && list.isJsonArray()) {
            for (JsonElement e : (JsonArray) list) {
                JsonObject o = e.getAsJsonObject();
                String id = o.get("id").getAsString();
                var key = ResourceKey.create(Registries.ENCHANTMENT, ServicesApi.id(id));
                Holder<Enchantment> h = reg.get(key).orElseThrow(() -> new IllegalArgumentException("Unknown enchantment: " + id));
                int level = o.has("level") ? o.get("level").getAsInt() : 1;
                if (level > 0) m.set(h, Math.min(255, level));
            }
        }
        return m.toImmutable();
    }

    /** Puts the item in the slot: a creative packet, or straight into the singleplayer world. */
    static String apply(LocalPlayer p, int slot, ItemStack s) {
        Minecraft mc = Minecraft.getInstance();
        if (p.isCreative()) {
            p.getInventory().setItem(slot, s.copy());
            mc.gameMode.handleCreativeModeItemAdd(s.copy(), menuSlot(slot));
            return "creative";
        }
        var server = mc.getSingleplayerServer();
        if (server != null) {
            String give = giveString(s, registries());
            int count = s.getCount();
            java.util.UUID id = p.getUUID();
            server.execute(() -> {
                ServerPlayer sp = server.getPlayerList().getPlayer(id);
                if (sp == null) return;
                ItemStack made = parse(give, server.registryAccess());
                made.setCount(count);
                sp.getInventory().setItem(slot, made);
                sp.inventoryMenu.broadcastChanges();
            });
            return "singleplayer";
        }
        throw new IllegalStateException("Changing items needs creative mode on a server (or a singleplayer world)");
    }

    /** Inventory index to InventoryMenu slot number. */
    static int menuSlot(int inv) {
        if (inv < 9) return 36 + inv;
        if (inv < 36) return inv;
        if (inv < 40) return 8 - (inv - 36);
        return 45;
    }
}
