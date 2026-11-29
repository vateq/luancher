package dev.luancher.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * TextureService: items drawn with another look on your screen only.
 * A rule matches items by id, by custom name, or by text in their NBT, and shows them as another item (every place:
 * inventory, hand, ground, item frames) or as a PNG picture (in menus, the hotbar and other screens).
 * PNGs come from the instance's textures folder or from an http(s) URL.
 */
public final class Textures {
    private Textures() {}

    static final class Rule {
        final int id;
        final LuaScript owner;
        String item;        // "minecraft:stick" or null = any item
        String name;        // part of the custom name (lower case) or null
        String nbt;         // text the item's NBT must contain, or null
        Identifier model;   // another item's model, or null
        String image;       // a loaded picture key, or null
        Rule(int id, LuaScript owner) { this.id = id; this.owner = owner; }
    }

    static final class Image {
        Identifier tex;
        int w, h;
        volatile String error;
        volatile boolean ready;
    }

    static final List<Rule> RULES = new CopyOnWriteArrayList<>();
    static final Map<String, Image> IMAGES = new ConcurrentHashMap<>();
    private static int nextId = 1;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL).build();

    static Path folder() { return FabricLoader.getInstance().getGameDir().resolve("textures"); }

    private static boolean matches(Rule r, ItemStack s) {
        if (r.item != null && !BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(r.item)) return false;
        if (r.name != null) {
            var n = s.get(DataComponents.CUSTOM_NAME);
            if (n == null || !n.getString().toLowerCase(Locale.ROOT).contains(r.name)) return false;
        }
        if (r.nbt != null) {
            try {
                if (Minecraft.getInstance().player == null || !NbtApi.encode(s).toString().contains(r.nbt)) return false;
            } catch (Throwable t) { return false; }
        }
        return true;
    }

    private static Rule find(ItemStack s, boolean wantImage) {
        if (RULES.isEmpty() || s == null || s.isEmpty()) return null;
        for (int i = RULES.size() - 1; i >= 0; i--) {
            Rule r = RULES.get(i);
            if (wantImage ? r.image == null : r.model == null) continue;
            if (matches(r, s)) return r;
        }
        return null;
    }

    /** ItemModelResolver: the stack drawn with another item's model. */
    public static ItemStack swap(ItemStack s) {
        Rule r = find(s, false);
        if (r == null) return s;
        ItemStack c = s.copy();
        c.set(DataComponents.ITEM_MODEL, r.model);
        return c;
    }

    /** GuiGraphicsExtractor.item: draws a PNG instead of the item. Returns true when it did. */
    public static boolean drawGui(GuiGraphicsExtractor g, ItemStack s, int x, int y) {
        Rule r = find(s, true);
        if (r == null) return false;
        Image img = IMAGES.get(r.image);
        if (img == null || !img.ready) return false;
        g.blit(RenderPipelines.GUI_TEXTURED, img.tex, x, y, 0, 0, 16, 16, img.w, img.h, img.w, img.h);
        return true;
    }

    private static void upload(String key, Image img, byte[] data) {
        Minecraft.getInstance().execute(() -> {
            try {
                NativeImage ni = NativeImage.read(data);
                img.w = ni.getWidth();
                img.h = ni.getHeight();
                img.tex = Identifier.fromNamespaceAndPath("luancher", "texture/" + Integer.toHexString(key.hashCode()) + "_" + IMAGES.size());
                Minecraft.getInstance().getTextureManager().register(img.tex, new DynamicTexture(() -> "luancher texture " + key, ni));
                img.ready = true;
            } catch (Throwable t) {
                img.error = "not a PNG picture (" + t.getMessage() + ")";
            }
        });
    }

    /** Loads a picture once: a file in the textures folder (or a full path) or an http(s) URL. */
    static Image load(String source) {
        return IMAGES.computeIfAbsent(source, key -> {
            Image img = new Image();
            if (key.startsWith("http://") || key.startsWith("https://")) {
                HttpRequest req = HttpRequest.newBuilder(URI.create(key)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "Luancher-Lua/1.0").GET().build();
                CLIENT.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray()).whenComplete((r, e) -> {
                    if (e != null) img.error = String.valueOf(e.getMessage());
                    else if (r.statusCode() / 100 != 2) img.error = "HTTP " + r.statusCode();
                    else if (r.body().length > 8 << 20) img.error = "larger than 8 MB";
                    else upload(key, img, r.body());
                });
            } else {
                Path p = folder().resolve(key).normalize();
                if (!Files.exists(p)) p = folder().resolve(key.endsWith(".png") ? key : key + ".png").normalize();
                try {
                    upload(key, img, Files.readAllBytes(p));
                } catch (Exception e) {
                    img.error = "no file " + p;
                }
            }
            return img;
        });
    }

    static void releaseOwnedBy(LuaScript s) {
        if (s == null) RULES.clear(); else RULES.removeIf(r -> r.owner == s);
    }

    static boolean owns(LuaScript s) { return RULES.stream().anyMatch(r -> r.owner == s); }

    static void register(Map<String, LuaApi.Native> n) {
        // textureRule(item|nil, name|nil, nbt|nil, kind "item"|"image", value) -> rule id
        n.put("textureRule", (sc, l) -> {
            Rule r = new Rule(nextId++, sc);
            if (!l.isNoneOrNil(1)) {
                String id = str(l, 1).toLowerCase(Locale.ROOT);
                r.item = id.contains(":") ? id : "minecraft:" + id;
            }
            if (!l.isNoneOrNil(2)) r.name = str(l, 2).toLowerCase(Locale.ROOT);
            if (!l.isNoneOrNil(3)) r.nbt = str(l, 3);
            String kind = str(l, 4), value = str(l, 5);
            if (kind.equals("item")) {
                String v = value.toLowerCase(Locale.ROOT);
                r.model = Identifier.parse(v.contains(":") ? v : "minecraft:" + v);
            } else {
                load(value);
                r.image = value;
            }
            RULES.add(r);
            return of((double) r.id);
        });
        n.put("textureRemove", (sc, l) -> {
            int id = (int) l.toNumber(1);
            return of(RULES.removeIf(r -> r.id == id && r.owner == sc));
        });
        n.put("textureClear", (sc, l) -> { releaseOwnedBy(sc); return NONE; });
        // textureStatus(source) -> "loading" | "ready" | error text
        n.put("textureStatus", (sc, l) -> {
            Image img = load(str(l, 1));
            return of(img.ready ? "ready" : img.error != null ? img.error : "loading");
        });
        n.put("textureFolder", (sc, l) -> {
            try { Files.createDirectories(folder()); } catch (Exception ignored) {}
            return of(folder().toString());
        });
        n.put("textureCount", (sc, l) -> of((double) RULES.stream().filter(r -> r.owner == sc).count()));
    }
}
