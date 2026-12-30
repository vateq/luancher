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
        final int id = nextImageId++;
        Identifier tex;
        int w, h;
        volatile String error;
        volatile boolean ready;
        volatile boolean disposed;
        volatile java.util.concurrent.CompletableFuture<?> request;
    }

    static final List<Rule> RULES = new CopyOnWriteArrayList<>();
    static final Map<String, Image> IMAGES = new ConcurrentHashMap<>();
    private static int nextId = 1, nextImageId = 1;
    private static final int MAX_BYTES = 8 << 20;
    private static int loadedPixels;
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

    /** Stop outstanding downloads before dropping the cache. A late callback must never repopulate it. */
    static void clearImages() {
        for (Image img : IMAGES.values()) {
            img.disposed = true;
            var request = img.request;
            if (request != null) request.cancel(true);
            if (img.ready) {
                try { Minecraft.getInstance().getTextureManager().release(img.tex); }
                catch (RuntimeException e) { LuaLog.warn("Luancher", "Texture release failed: " + e.getMessage()); }
            }
        }
        loadedPixels = 0;
        IMAGES.clear();
    }

    private static void upload(String key, Image img, byte[] data) {
        if (data.length > MAX_BYTES) { img.error = "larger than 8 MB"; return; }
        var header = java.nio.ByteBuffer.wrap(data);
        if (data.length < 24 || header.getLong(0) != 0x89504E470D0A1A0AL || header.getInt(12) != 0x49484452) {
            img.error = "not a PNG picture";
            return;
        }
        int width = header.getInt(16), height = header.getInt(20);
        if (width <= 0 || height <= 0 || width > 4096 || height > 4096) {
            img.error = "PNG dimensions must be between 1 and 4096";
            return;
        }
        if (img.disposed) return;
        Minecraft.getInstance().execute(() -> {
            if (img.disposed) return;
            if (width * height > 16_777_216 - loadedPixels) {
                img.error = "Texture memory limit reached. Use Clear to release images";
                return;
            }
            NativeImage pixels = null;
            DynamicTexture texture = null;
            try {
                pixels = NativeImage.read(data);
                img.w = pixels.getWidth();
                img.h = pixels.getHeight();
                img.tex = Identifier.fromNamespaceAndPath("luancher", "texture/" + Integer.toHexString(key.hashCode()) + "_" + img.id);
                texture = new DynamicTexture(() -> "luancher texture " + key, pixels);
                Minecraft.getInstance().getTextureManager().register(img.tex, texture);
                loadedPixels += img.w * img.h;
                img.ready = true;
            } catch (Throwable t) {
                if (texture != null) texture.close(); else if (pixels != null) pixels.close();
                img.error = "not a PNG picture (" + t.getMessage() + ")";
            }
        });
    }

    /** Loads a picture once: a file in the textures folder (or a full path) or an http(s) URL. */
    static Image load(String source) {
        return IMAGES.computeIfAbsent(source, key -> {
            Image img = new Image();
            try {
                if (key.startsWith("http://") || key.startsWith("https://")) {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(key)).timeout(Duration.ofSeconds(20))
                        .header("User-Agent", "Luancher-Lua/1.0").GET().build();
                    var request = CLIENT.sendAsync(req, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BYTES));
                    img.request = request;
                    request.whenComplete((response, failure) -> {
                        img.request = null;
                        if (img.disposed) return;
                        if (failure != null) img.error = String.valueOf(failure.getMessage());
                        else if (response.statusCode() / 100 != 2) img.error = "HTTP " + response.statusCode();
                        else upload(key, img, response.body());
                    });
                } else {
                    Path p = folder().resolve(key).normalize();
                    if (!Files.exists(p) && !key.endsWith(".png")) p = folder().resolve(key + ".png").normalize();
                    try (var stream = Files.newInputStream(p)) { upload(key, img, stream.readNBytes(MAX_BYTES + 1)); }
                }
            } catch (Exception e) { img.error = "Could not load PNG: " + e.getMessage(); }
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
