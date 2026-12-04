package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * Luancher UI (LocalGui / MinecraftGui / WorldGui, Frame, TextButton, ...). Lua owns the objects and their properties;
 * Java keeps a mirror for layout, drawing and input. Everything is drawn at the LuaClient GUI scale, independent from
 * Minecraft's. Elements with the "minecraft" style (everything inside a MinecraftGui) use the game's own widget sprites
 * and font.
 */
final class UiApi {
    private UiApi() {}

    static final class El {
        final int id;
        final LuaScript owner;
        final String cls;
        El parent;
        final List<El> children = new ArrayList<>();
        boolean visible = true, enabled = true, draggable, autoButtonColor = true, clips, active = true;
        double pxs, pxo, pys, pyo;
        double sxs, sxo = 100, sys, syo = 100;
        double ax, ay;
        int bg = 0x1A1F2B, border = 0x2E3648, textColor = 0xE8EBF2, accent = Ui.ACCENT & 0xFFFFFF;
        double bgT, textT, textSize = 8;
        int borderPx = 1, z = 1, order;
        String text = "", placeholder = "", align = "center", valign = "center", selected = "";
        double value, min, max = 100, step;
        String[] options = new String[0];
        ItemStack item = ItemStack.EMPTY;
        /** ImageLabel / ImageButton: a PNG (textures folder, full path or URL, or "luancher:logo"), tint, how it fits. */
        String image = "", scaleType = "stretch";
        int imageColor = 0xFFFFFF;
        double imageT;
        double padding = 4;
        boolean horizontal, wrapped;
        double scrollY, contentH;
        /** ScreenGui only: where it is shown (comma list: game, mainmenu, multiplayer, inventory, chat, pause, everywhere). */
        String showOn = "game";
        /** "" = like the parent, "minecraft" = the game's own widgets, "local" = Luancher style. */
        String style = "";
        /** UICorner / UIStroke / UIGradient / UIPadding applied to this element (set from Lua). */
        double corner, strokeW, strokeT, gradRot;
        int strokeColor = 0x000000, gradFrom = 0xFFFFFF, gradTo = 0xFFFFFF;
        double gradT0, gradT1;
        boolean gradient;
        double padL, padT, padR, padB;
        /** BillboardGui only: what it floats above. */
        int adEntity = -1;
        double[] adPoint;
        double studsOffset = 0.5, maxDistance = 256;
        // Computed every frame. x, y, w, h are in the element's own pixels: Lua UI pixels, or Minecraft GUI pixels
        // inside a MinecraftGui (k = how many own pixels one Lua UI pixel is).
        int x, y, w, h;
        float k = 1;
        boolean shown;

        El(int id, LuaScript owner, String cls) {
            this.id = id;
            this.owner = owner;
            this.cls = cls;
            applyDefaults();
        }

        private void applyDefaults() {
            switch (cls) {
                case "ScreenGui" -> { sxs = 1; sys = 1; sxo = 0; syo = 0; bgT = 1; borderPx = 0; }
                case "BillboardGui" -> { sxo = 100; syo = 30; bgT = 1; borderPx = 0; }
                case "TextLabel" -> { sxo = 100; syo = 16; bgT = 1; borderPx = 0; }
                case "TextButton" -> { sxo = 100; syo = 18; bg = 0x2B3346; }
                case "TextBox" -> { sxo = 120; syo = 18; bg = 0x10141C; align = "left"; }
                case "Toggle", "Checkbox" -> { sxo = 120; syo = 16; bgT = 1; borderPx = 0; align = "left"; }
                case "Slider" -> { sxo = 140; syo = 24; bgT = 1; borderPx = 0; }
                case "Dropdown" -> { sxo = 120; syo = 18; bg = 0x232A3A; align = "left"; }
                case "ItemIcon" -> { sxo = 20; syo = 20; bgT = 1; borderPx = 0; }
                case "ImageLabel", "ImageButton" -> { sxo = 100; syo = 100; bgT = 1; borderPx = 0; }
                case "ScrollingFrame" -> { clips = true; }
                default -> { }
            }
        }

        boolean interactive() {
            return switch (cls) {
                case "TextButton", "TextBox", "Toggle", "Checkbox", "Slider", "Dropdown", "ImageButton" -> enabled;
                default -> false;
            };
        }
    }

    private static final Map<Integer, El> ELEMENTS = new HashMap<>();
    private static int nextId = 1;
    private static int orderCounter;
    private static final List<El> DRAWN = new ArrayList<>();
    private static final Object TEXT_OWNER = new Object();
    private static El hovered, pressed, dragging, activeSlider, focused, openDropdown;
    private static double dragOffX, dragOffY;
    private static int dropX, dropY, dropW, dropRowH;
    private static long caretBlink;

    // ------------------------------------------------------------------ natives

    static void register(Map<String, LuaApi.Native> n) {
        n.put("uiNew", (sc, l) -> {
            String cls = str(l, 1);
            if (!CLASSES.contains(cls)) throw new IllegalArgumentException("Unknown UI class: " + cls + ". Available: " + String.join(", ", CLASSES));
            if (ELEMENTS.size() > 5000) throw new IllegalStateException("Too many UI elements (limit 5000)");
            El e = new El(nextId++, sc, cls);
            e.order = orderCounter++;
            ELEMENTS.put(e.id, e);
            return of((double) e.id);
        });
        n.put("uiParent", (sc, l) -> {
            El e = el(sc, l, 1);
            El p = l.isNoneOrNil(2) ? null : el(sc, l, 2);
            for (El a = p; a != null; a = a.parent) if (a == e) throw new IllegalArgumentException("An element cannot be put inside itself");
            if (e.parent != null) e.parent.children.remove(e);
            e.parent = p;
            if (p != null) p.children.add(e);
            return NONE;
        });
        n.put("uiSet", (sc, l) -> { set(el(sc, l, 1), str(l, 2), l, 3); return NONE; });
        n.put("uiSetUDim", (sc, l) -> {
            El e = el(sc, l, 1);
            double a = l.toNumber(3), b = l.toNumber(4), c = l.toNumber(5), d = l.toNumber(6);
            switch (str(l, 2)) {
                case "Position" -> { e.pxs = a; e.pxo = b; e.pys = c; e.pyo = d; }
                case "Size" -> { e.sxs = a; e.sxo = b; e.sys = c; e.syo = d; }
                case "AnchorPoint" -> { e.ax = a; e.ay = b; }
                default -> throw new IllegalArgumentException("Unknown property " + str(l, 2));
            }
            return NONE;
        });
        n.put("uiDestroy", (sc, l) -> { destroy(el(sc, l, 1)); return NONE; });
        n.put("uiAbsolute", (sc, l) -> {
            El e = el(sc, l, 1);
            return of((double) e.x, (double) e.y, (double) e.w, (double) e.h, e.shown);
        });
        n.put("uiFocus", (sc, l) -> {
            El e = el(sc, l, 1);
            if (l.toBoolean(2)) focus(e); else if (focused == e) unfocus(false);
            return NONE;
        });
        n.put("uiSetOptions", (sc, l) -> {
            El e = el(sc, l, 1);
            String s = str(l, 2);
            e.options = s.isEmpty() ? new String[0] : s.split("\n", -1);
            return NONE;
        });
    }

    private static final List<String> CLASSES = List.of("ScreenGui", "BillboardGui", "Frame", "TextLabel", "TextButton", "TextBox",
        "Toggle", "Checkbox", "Slider", "Dropdown", "ScrollingFrame", "UIListLayout", "ItemIcon", "ImageLabel", "ImageButton");

    private static El el(LuaScript sc, party.iroiro.luajava.Lua l, int i) {
        El e = ELEMENTS.get((int) l.toNumber(i));
        if (e == null || e.owner != sc) throw new IllegalStateException("The UI element was destroyed (Destroy)");
        return e;
    }

    private static int color(double v) { return ((int) v) & 0xFFFFFF; }

    private static void set(El e, String key, party.iroiro.luajava.Lua l, int i) {
        switch (key) {
            case "Visible" -> e.visible = l.toBoolean(i);
            case "Enabled" -> e.enabled = l.toBoolean(i);
            case "Active" -> e.active = l.toBoolean(i);
            case "Draggable" -> e.draggable = l.toBoolean(i);
            case "AutoButtonColor" -> e.autoButtonColor = l.toBoolean(i);
            case "ClipsDescendants" -> e.clips = l.toBoolean(i);
            case "TextWrapped" -> e.wrapped = l.toBoolean(i);
            case "BackgroundColor3" -> e.bg = color(l.toNumber(i));
            case "BorderColor3" -> e.border = color(l.toNumber(i));
            case "TextColor3" -> e.textColor = color(l.toNumber(i));
            case "AccentColor3" -> e.accent = color(l.toNumber(i));
            case "BackgroundTransparency" -> e.bgT = clamp01(l.toNumber(i));
            case "TextTransparency" -> e.textT = clamp01(l.toNumber(i));
            case "TextSize" -> e.textSize = Math.max(4, Math.min(64, l.toNumber(i)));
            case "BorderSizePixel" -> e.borderPx = (int) Math.max(0, Math.min(8, l.toNumber(i)));
            case "ZIndex", "DisplayOrder" -> e.z = (int) l.toNumber(i);
            case "LayoutOrder" -> e.order = (int) l.toNumber(i);
            case "Text" -> e.text = str(l, i);
            case "PlaceholderText" -> e.placeholder = str(l, i);
            case "TextXAlignment" -> e.align = str(l, i).toLowerCase(Locale.ROOT);
            case "TextYAlignment" -> e.valign = str(l, i).toLowerCase(Locale.ROOT);
            case "Value" -> {
                if (l.isBoolean(i)) e.value = l.toBoolean(i) ? 1 : 0;
                else e.value = l.toNumber(i);
            }
            case "Min" -> e.min = l.toNumber(i);
            case "Max" -> e.max = l.toNumber(i);
            case "Step" -> e.step = Math.max(0, l.toNumber(i));
            case "Selected" -> e.selected = str(l, i);
            case "Padding" -> e.padding = l.toNumber(i);
            case "FillDirection" -> e.horizontal = str(l, i).equalsIgnoreCase("horizontal");
            case "CanvasPosition" -> e.scrollY = Math.max(0, l.toNumber(i));
            case "ShowOn" -> e.showOn = str(l, i).toLowerCase(Locale.ROOT);
            case "Style" -> e.style = str(l, i).toLowerCase(Locale.ROOT);
            case "AdorneeEntity" -> { e.adEntity = (int) l.toNumber(i); e.adPoint = null; }
            case "AdorneePoint" -> { e.adEntity = -1; e.adPoint = new double[]{l.toNumber(i), l.toNumber(i + 1), l.toNumber(i + 2)}; }
            case "AdorneeNone" -> { e.adEntity = -1; e.adPoint = null; }
            case "StudsOffset" -> e.studsOffset = l.toNumber(i);
            case "MaxDistance" -> e.maxDistance = l.toNumber(i);
            case "CornerRadius" -> e.corner = Math.max(0, l.toNumber(i));
            case "StrokeThickness" -> e.strokeW = Math.max(0, Math.min(16, l.toNumber(i)));
            case "StrokeColor" -> e.strokeColor = color(l.toNumber(i));
            case "StrokeTransparency" -> e.strokeT = clamp01(l.toNumber(i));
            case "Gradient" -> e.gradient = l.toBoolean(i);
            case "GradientFrom" -> e.gradFrom = color(l.toNumber(i));
            case "GradientTo" -> e.gradTo = color(l.toNumber(i));
            case "GradientRotation" -> e.gradRot = l.toNumber(i);
            case "GradientTransparencyFrom" -> e.gradT0 = clamp01(l.toNumber(i));
            case "GradientTransparencyTo" -> e.gradT1 = clamp01(l.toNumber(i));
            case "PaddingLeft" -> e.padL = l.toNumber(i);
            case "PaddingTop" -> e.padT = l.toNumber(i);
            case "PaddingRight" -> e.padR = l.toNumber(i);
            case "PaddingBottom" -> e.padB = l.toNumber(i);
            case "Image" -> e.image = str(l, i).trim();
            case "ImageColor3" -> e.imageColor = color(l.toNumber(i));
            case "ImageTransparency" -> e.imageT = clamp01(l.toNumber(i));
            case "ScaleType" -> e.scaleType = str(l, i).toLowerCase(Locale.ROOT);
            case "Item" -> {
                String raw = str(l, i);
                e.item = raw.isEmpty() ? ItemStack.EMPTY : ServicesApi.stack(raw, 1);
            }
            default -> { /* Name and other Lua-only properties */ }
        }
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    private static boolean cursorOn(El e) { return hovered == e || pressed == e; }

    /** An ImageLabel's picture: Stretch (fills the box), Fit (whole picture, kept in shape) or Crop (fills, cut to shape). */
    private static void drawImage(GuiGraphicsExtractor g, El e, boolean hot) {
        if (e.image.isEmpty() || e.w <= 0 || e.h <= 0) return;
        net.minecraft.resources.Identifier id;
        int tw, th;
        if (e.image.equalsIgnoreCase("luancher:logo")) {
            tw = th = 128;
            id = Logo.texture(128);
        } else {
            Textures.Image img = Textures.load(e.image);
            if (!img.ready) return;
            id = img.tex;
            tw = img.w;
            th = img.h;
        }
        int dx = e.x, dy = e.y, dw = e.w, dh = e.h;
        float u = 0, v = 0;
        int uw = tw, vh = th;
        double sx = (double) e.w / tw, sy = (double) e.h / th;
        if (e.scaleType.equals("fit")) {
            double s = Math.min(sx, sy);
            dw = Math.max(1, (int) Math.round(tw * s));
            dh = Math.max(1, (int) Math.round(th * s));
            dx = e.x + (e.w - dw) / 2;
            dy = e.y + (e.h - dh) / 2;
        } else if (e.scaleType.equals("crop")) {
            double s = Math.max(sx, sy);
            uw = Math.max(1, (int) Math.round(e.w / s));
            vh = Math.max(1, (int) Math.round(e.h / s));
            u = (tw - uw) / 2f;
            v = (th - vh) / 2f;
        }
        int rgb = hot ? (Ui.brighten(0xFF000000 | e.imageColor) & 0xFFFFFF) : e.imageColor;
        g.blit(RenderPipelines.GUI_TEXTURED, id, dx, dy, u, v, dw, dh, uw, vh, tw, th, argb(rgb, e.imageT));
    }

    private static void destroy(El e) {
        for (El c : new ArrayList<>(e.children)) destroy(c);
        if (e.parent != null) e.parent.children.remove(e);
        e.parent = null;
        ELEMENTS.remove(e.id);
        if (hovered == e) hovered = null;
        if (pressed == e) pressed = null;
        if (dragging == e) dragging = null;
        if (activeSlider == e) activeSlider = null;
        if (focused == e) focused = null;
        if (openDropdown == e) openDropdown = null;
    }

    static boolean owns(LuaScript s) {
        for (El e : ELEMENTS.values()) if (e.owner == s) return true;
        return false;
    }

    static void removeOwnedBy(LuaScript s) {
        for (El e : new ArrayList<>(ELEMENTS.values())) if (e.owner == s && ELEMENTS.containsKey(e.id)) destroy(e);
    }

    static boolean hasFocusedTextBox() { return focused != null; }

    /** True while Lua UI owns the mouse (a pressed button, a dragged frame or slider). */
    static boolean capturing() { return pressed != null || dragging != null || activeSlider != null; }

    // ------------------------------------------------------------------ scale & mouse

    /** Ratio between the LuaClient GUI scale and Minecraft's current GUI scale. */
    static float factor() {
        Minecraft mc = Minecraft.getInstance();
        double mcScale = Math.max(1, mc.getWindow().getGuiScale());
        return (float) (ClientConfig.get().guiScale / mcScale);
    }

    static double[] viewport() {
        Minecraft mc = Minecraft.getInstance();
        float f = factor();
        return new double[]{mc.getWindow().getGuiScaledWidth() / f, mc.getWindow().getGuiScaledHeight() / f};
    }

    static double[] mouse() {
        Minecraft mc = Minecraft.getInstance();
        float f = factor();
        return new double[]{mc.mouseHandler.getScaledXPos(mc.getWindow()) / f, mc.mouseHandler.getScaledYPos(mc.getWindow()) / f};
    }

    // ------------------------------------------------------------------ layout & drawing

    /** Tags for where the player is now, matched against ScreenGui.ShowOn. */
    private static java.util.Set<String> context(Minecraft mc) {
        java.util.Set<String> t = new java.util.HashSet<>();
        t.add("everywhere");
        if (mc.level != null) t.add("game");
        var s = mc.gui.screen();
        if (s == null) t.add("hud");
        else if (s instanceof net.minecraft.client.gui.screens.TitleScreen) t.add("mainmenu");
        else if (s instanceof net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen) t.add("multiplayer");
        else if (s instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) t.add("inventory");
        else if (s instanceof net.minecraft.client.gui.screens.ChatScreen) t.add("chat");
        else if (s instanceof net.minecraft.client.gui.screens.PauseScreen) t.add("pause");
        return t;
    }

    private static boolean shownHere(String showOn, java.util.Set<String> here) {
        for (String tag : showOn.split(",")) if (here.contains(tag.trim())) return true;
        return false;
    }

    static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        DRAWN.clear();
        float f = factor();
        double[] vp = viewport();
        g.pose().pushMatrix();
        g.pose().scale(f, f);
        boolean cursor = mc.gui.screen() != null && !(mc.gui.screen() instanceof ScaledScreen);
        double[] m = mouse();
        List<El> roots = new ArrayList<>();
        for (El e : ELEMENTS.values()) if ((e.cls.equals("ScreenGui") || e.cls.equals("BillboardGui")) && e.parent == null) roots.add(e);
        Billboards.draw(g);
        roots.sort(Comparator.comparingInt((El e) -> e.z).thenComparingInt(e -> e.order));
        java.util.Set<String> here = context(mc);
        for (El r : roots) {
            if (!r.enabled || !r.visible || !shownHere(r.showOn, here)) { markHidden(r); continue; }
            // A MinecraftGui uses Minecraft's own GUI scale, so it fits next to the game's widgets.
            boolean own = r.cls.equals("ScreenGui") && minecraftStyle(r);
            r.k = own ? f : 1;
            if (r.cls.equals("BillboardGui")) {
                if (!placeBillboard(mc, r, vp)) { markHidden(r); continue; }
            } else { r.x = 0; r.y = 0; r.w = (int) Math.round(vp[0] * r.k); r.h = (int) Math.round(vp[1] * r.k); }
            r.shown = true;
            if (own) { g.pose().pushMatrix(); g.pose().scale(1 / f, 1 / f); }
            if (r.cls.equals("BillboardGui")) drawElement(g, mc.font, r, m, cursor);
            drawChildren(g, mc.font, r, m, cursor);
            if (own) g.pose().popMatrix();
        }
        if (openDropdown != null && openDropdown.shown) {
            float k = openDropdown.k;
            if (k != 1) { g.pose().pushMatrix(); g.pose().scale(1 / k, 1 / k); }
            mcText = minecraftStyle(openDropdown);
            drawDropdownList(g, mc.font, new double[]{m[0] * k, m[1] * k});
            if (k != 1) g.pose().popMatrix();
        }
        drawNotifications(g, mc.font, vp);
        g.pose().popMatrix();
        updateHover(cursor ? topAt(m[0], m[1], true) : null);
    }

    /** Puts a BillboardGui centered above its entity or point. false = not visible now. */
    private static boolean placeBillboard(Minecraft mc, El r, double[] vp) {
        if (mc.level == null || mc.player == null) return false;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double x, y, z;
        if (r.adEntity >= 0) {
            var ent = mc.level.getEntity(r.adEntity);
            if (ent == null || ent.isRemoved()) return false;
            var p = ent.getPosition(pt);
            x = p.x; y = p.y + ent.getBbHeight() + r.studsOffset; z = p.z;
        } else if (r.adPoint != null) {
            x = r.adPoint[0]; y = r.adPoint[1] + r.studsOffset; z = r.adPoint[2];
        } else return false;
        if (mc.player.getEyePosition(pt).distanceTo(new net.minecraft.world.phys.Vec3(x, y, z)) > r.maxDistance) return false;
        double[] s = CameraMods.worldToScreen(x, y, z);
        if (s == null) return false;
        r.w = (int) Math.round(r.sxs * vp[0] + r.sxo);
        r.h = (int) Math.round(r.sys * vp[1] + r.syo);
        r.x = (int) Math.round(s[0] - r.w / 2.0);
        r.y = (int) Math.round(s[1] - r.h);
        return r.x + r.w > 0 && r.x < vp[0] && r.y + r.h > 0 && r.y < vp[1];
    }

    private static void markHidden(El e) {
        e.shown = false;
        for (El c : e.children) markHidden(c);
    }

    private static List<El> sortedChildren(El p) {
        List<El> list = new ArrayList<>(p.children);
        list.sort(Comparator.comparingInt((El e) -> e.z).thenComparingInt(e -> e.order));
        return list;
    }

    private static void drawChildren(GuiGraphicsExtractor g, Font font, El p, double[] m, boolean cursor) {
        El layout = null;
        for (El c : p.children) if (c.cls.equals("UIListLayout")) layout = c;
        double cursorPos = 0;
        double maxExtent = 0;
        int scroll = p.cls.equals("ScrollingFrame") ? (int) p.scrollY : 0;
        boolean clip = p.clips && !p.cls.equals("ScreenGui");
        if (clip) g.enableScissor(p.x, p.y, p.x + p.w, p.y + p.h);
        // UIPadding shrinks the area the children are placed in.
        double px0 = p.x + p.padL, py0 = p.y + p.padT, pw = Math.max(0, p.w - p.padL - p.padR), ph = Math.max(0, p.h - p.padT - p.padB);
        for (El c : layout == null ? sortedChildren(p) : layoutOrder(p)) {
            c.k = p.k;
            if (c.cls.equals("UIListLayout") || c.cls.equals("ScreenGui")) { c.shown = false; continue; }
            if (!c.visible) { markHidden(c); continue; }
            c.w = (int) Math.round(c.sxs * pw + c.sxo);
            c.h = (int) Math.round(c.sys * ph + c.syo);
            if (layout != null) {
                double pad = layout.padding;
                if (layout.horizontal) {
                    c.x = (int) Math.round(px0 + cursorPos);
                    c.y = (int) Math.round(py0 + c.pys * ph + c.pyo) - scroll;
                    cursorPos += c.w + pad;
                } else {
                    c.x = (int) Math.round(px0 + c.pxs * pw + c.pxo);
                    c.y = (int) Math.round(py0 + cursorPos) - scroll;
                    cursorPos += c.h + pad;
                }
            } else {
                c.x = (int) Math.round(px0 + c.pxs * pw + c.pxo - c.ax * c.w);
                c.y = (int) Math.round(py0 + c.pys * ph + c.pyo - c.ay * c.h) - scroll;
            }
            maxExtent = Math.max(maxExtent, c.y + scroll + c.h - p.y + p.padB);
            c.shown = true;
            drawElement(g, font, c, m, cursor);
            drawChildren(g, font, c, m, cursor);
        }
        if (clip) g.disableScissor();
        p.contentH = maxExtent;
        if (p.cls.equals("ScrollingFrame")) {
            p.scrollY = Math.max(0, Math.min(p.scrollY, Math.max(0, p.contentH - p.h)));
            if (p.contentH > p.h) {
                int barH = Math.max(10, (int) (p.h * (p.h / p.contentH)));
                int barY = p.y + (int) ((p.h - barH) * (p.scrollY / Math.max(1, p.contentH - p.h)));
                g.fill(p.x + p.w - 3, barY, p.x + p.w - 1, barY + barH, 0xA0FFFFFF);
            }
        }
    }

    private static List<El> layoutOrder(El p) {
        List<El> list = new ArrayList<>(p.children);
        list.sort(Comparator.comparingInt(e -> e.order));
        return list;
    }

    private static int argb(int rgb, double transparency) {
        int a = (int) Math.round((1 - transparency) * 255);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    /** Multiplies two RGB colors (UIGradient tints the background color). */
    private static int mul(int a, int b) {
        int r = ((a >> 16) & 0xFF) * ((b >> 16) & 0xFF) / 255, gg = ((a >> 8) & 0xFF) * ((b >> 8) & 0xFF) / 255, bb = (a & 0xFF) * (b & 0xFF) / 255;
        return (r << 16) | (gg << 8) | bb;
    }

    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");
    private static final Identifier FIELD = Identifier.withDefaultNamespace("widget/text_field");
    private static final Identifier FIELD_HI = Identifier.withDefaultNamespace("widget/text_field_highlighted");
    private static final Identifier SLIDER = Identifier.withDefaultNamespace("widget/slider");
    private static final Identifier SLIDER_HI = Identifier.withDefaultNamespace("widget/slider_highlighted");
    private static final Identifier HANDLE = Identifier.withDefaultNamespace("widget/slider_handle");
    private static final Identifier HANDLE_HI = Identifier.withDefaultNamespace("widget/slider_handle_highlighted");
    private static final Identifier CHECK = Identifier.withDefaultNamespace("widget/checkbox");
    private static final Identifier CHECK_HI = Identifier.withDefaultNamespace("widget/checkbox_highlighted");
    private static final Identifier CHECK_ON = Identifier.withDefaultNamespace("widget/checkbox_selected");
    private static final Identifier CHECK_ON_HI = Identifier.withDefaultNamespace("widget/checkbox_selected_highlighted");

    /** True while the element being drawn uses the Minecraft style (game font with shadow). */
    private static boolean mcText;

    static boolean minecraftStyle(El e) {
        for (El a = e; a != null; a = a.parent) if (!a.style.isEmpty()) return a.style.equals("minecraft");
        return false;
    }

    private static void sprite(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h, double transparency) {
        if (transparency <= 0) g.blitSprite(RenderPipelines.GUI_TEXTURED, id, x, y, w, h);
        else g.blitSprite(RenderPipelines.GUI_TEXTURED, id, x, y, w, h, argb(0xFFFFFF, transparency));
    }

    /** Draws an element like the game's own widgets. false = not a widget, draw it the normal way. */
    private static boolean drawMinecraft(GuiGraphicsExtractor g, Font font, El e, boolean cursor) {
        boolean hov = cursor && hovered == e && e.enabled;
        int tc = argb(e.enabled ? e.textColor : 0xA0A0A0, e.textT);
        switch (e.cls) {
            case "TextButton" -> {
                sprite(g, !e.enabled ? BUTTON_OFF : hov || pressed == e ? BUTTON_HI : BUTTON, e.x, e.y, e.w, e.h, e.bgT >= 1 ? 0 : e.bgT);
                drawText(g, font, e, e.text, tc, 3);
            }
            case "TextBox" -> {
                sprite(g, focused == e ? FIELD_HI : FIELD, e.x, e.y, e.w, e.h, 0);
                boolean empty = e.text.isEmpty();
                String shown = empty && focused != e ? e.placeholder : e.text;
                int color = empty && focused != e ? argb(0x707070, e.textT) : argb(0xE0E0E0, e.textT);
                if (focused == e && (System.currentTimeMillis() - caretBlink) % 1000 < 500) shown = shown + "_";
                drawText(g, font, e, shown, color, 4);
            }
            case "Toggle", "Checkbox" -> {
                boolean on = e.value != 0;
                int box = Math.min(17, e.h);
                int by = e.y + (e.h - box) / 2;
                sprite(g, on ? (hov ? CHECK_ON_HI : CHECK_ON) : (hov ? CHECK_HI : CHECK), e.x, by, box, box, 0);
                drawTextAt(g, font, e, e.text, e.x + box + 4, tc, e.w - box - 4);
            }
            case "Slider" -> {
                sprite(g, hov || activeSlider == e ? SLIDER_HI : SLIDER, e.x, e.y, e.w, e.h, 0);
                double frac = e.max > e.min ? (e.value - e.min) / (e.max - e.min) : 0;
                int kx = e.x + (int) Math.round(Math.max(0, Math.min(1, frac)) * (e.w - 8));
                sprite(g, hov || activeSlider == e ? HANDLE_HI : HANDLE, kx, e.y, 8, e.h, 0);
                String label = e.text.isEmpty() ? fmt(e.value) : e.text + ": " + fmt(e.value);
                drawText(g, font, e, label, tc, 3);
            }
            case "Dropdown" -> {
                sprite(g, hov || openDropdown == e ? BUTTON_HI : BUTTON, e.x, e.y, e.w, e.h, 0);
                String s = e.selected.isEmpty() ? (e.text.isEmpty() ? "Choose…" : e.text) : e.selected;
                drawTextAt(g, font, e, s, e.x + 5, tc, e.w - 18);
                g.text(font, openDropdown == e ? "▲" : "▼", e.x + e.w - 11, e.y + (e.h - 8) / 2, 0xFFFFFFFF, true);
            }
            default -> { return false; }
        }
        return true;
    }

    private static void drawElement(GuiGraphicsExtractor g, Font font, El e, double[] m, boolean cursor) {
        DRAWN.add(e);
        mcText = minecraftStyle(e);
        if (mcText && drawMinecraft(g, font, e, cursor)) return;
        int bg = e.bg;
        if (e.cls.equals("TextButton") && e.autoButtonColor && cursor && e.enabled) {
            if (pressed == e) bg = shade(bg, -20);
            else if (hovered == e) bg = shade(bg, 22);
        }
        boolean fancy = e.corner > 0 || e.gradient;
        if (e.bgT < 1) {
            if (fancy) {
                int a = argb(bg, e.bgT), b = a;
                boolean vertical = true;
                if (e.gradient) {
                    double rot = ((e.gradRot % 360) + 360) % 360;
                    boolean flip = rot > 135 && rot <= 315;
                    vertical = (rot > 45 && rot <= 135) || (rot > 225 && rot <= 315);
                    a = argb(mul(bg, flip ? e.gradTo : e.gradFrom), 1 - (1 - e.bgT) * (1 - (flip ? e.gradT1 : e.gradT0)));
                    b = argb(mul(bg, flip ? e.gradFrom : e.gradTo), 1 - (1 - e.bgT) * (1 - (flip ? e.gradT0 : e.gradT1)));
                }
                if (!Shapes.fill(g, e.x, e.y, e.w, e.h, e.corner, a, b, vertical)) g.fill(e.x, e.y, e.x + e.w, e.y + e.h, a);
            } else g.fill(e.x, e.y, e.x + e.w, e.y + e.h, argb(bg, e.bgT));
        }
        if (e.strokeW > 0) {
            int sc = argb(focused == e ? e.accent : e.strokeColor, e.strokeT);
            if (!Shapes.stroke(g, e.x, e.y, e.w, e.h, e.corner, e.strokeW, sc)) g.outline(e.x - 1, e.y - 1, e.w + 2, e.h + 2, sc);
        } else if (e.borderPx > 0 && e.bgT < 1 && e.corner <= 0) {
            int bc = argb(focused == e ? e.accent : e.border, e.bgT);
            for (int i = 0; i < e.borderPx; i++) g.outline(e.x - i, e.y - i, e.w + 2 * i, e.h + 2 * i, bc);
        }
        int tc = argb(e.enabled ? e.textColor : 0x8B93A7, e.textT);
        switch (e.cls) {
            case "TextLabel", "TextButton" -> drawText(g, font, e, e.text, tc, 3);
            case "ImageLabel", "ImageButton" -> {
                drawImage(g, e, e.cls.equals("ImageButton") && e.enabled && e.autoButtonColor && cursorOn(e));
                if (!e.text.isEmpty()) drawText(g, font, e, e.text, tc, 3);
            }
            case "TextBox" -> {
                boolean empty = e.text.isEmpty();
                String shown = empty && focused != e ? e.placeholder : e.text;
                int color = empty && focused != e ? argb(0x8B93A7, e.textT) : tc;
                if (focused == e && (System.currentTimeMillis() - caretBlink) % 1000 < 500) shown = shown + "_";
                drawText(g, font, e, shown, color, 4);
            }
            case "Toggle" -> {
                boolean on = e.value != 0;
                int sx = e.x + e.w - 22, sy = e.y + (e.h - 10) / 2;
                g.fill(sx, sy, sx + 20, sy + 10, on ? argb(shade(e.accent, -90), 0) : 0xFF3A4256);
                g.outline(sx, sy, 20, 10, on ? argb(e.accent, 0) : 0xFF2E3648);
                int knob = on ? sx + 11 : sx + 2;
                g.fill(knob, sy + 2, knob + 7, sy + 8, on ? argb(e.accent, 0) : 0xFF8B93A7);
                drawTextAt(g, font, e, e.text, e.x + 2, tc, e.w - 26);
            }
            case "Checkbox" -> {
                boolean on = e.value != 0;
                int bx = e.x + 1, by = e.y + (e.h - 10) / 2;
                g.fill(bx, by, bx + 10, by + 10, 0xFF10141C);
                g.outline(bx, by, 10, 10, on ? argb(e.accent, 0) : 0xFF5A6378);
                if (on) g.fill(bx + 2, by + 2, bx + 8, by + 8, argb(e.accent, 0));
                drawTextAt(g, font, e, e.text, e.x + 15, tc, e.w - 16);
            }
            case "Slider" -> {
                String label = e.text.isEmpty() ? fmt(e.value) : e.text + ": " + fmt(e.value);
                drawTextAt(g, font, e, label, e.x + 1, tc, e.w - 2, e.y + 1);
                int ty = e.y + e.h - 7;
                g.fill(e.x + 2, ty, e.x + e.w - 2, ty + 3, 0xFF3A4256);
                double frac = e.max > e.min ? (e.value - e.min) / (e.max - e.min) : 0;
                int kx = e.x + 2 + (int) Math.round(Math.max(0, Math.min(1, frac)) * (e.w - 8));
                g.fill(e.x + 2, ty, kx + 2, ty + 3, argb(e.accent, 0));
                g.fill(kx, ty - 3, kx + 5, ty + 6, hovered == e || activeSlider == e ? 0xFFFFFFFF : 0xFFD0D5E0);
            }
            case "Dropdown" -> {
                String s = e.selected.isEmpty() ? (e.text.isEmpty() ? "Choose…" : e.text) : e.selected;
                drawTextAt(g, font, e, s, e.x + 4, tc, e.w - 16);
                Ui.sharp(g, font, openDropdown == e ? "▲" : "▼", e.x + e.w - 10, e.y + (e.h - 8) / 2, argb(0x8B93A7, 0), false);
            }
            case "ItemIcon" -> {
                if (!e.item.isEmpty()) {
                    float s = Math.min(e.w, e.h) / 16f;
                    g.pose().pushMatrix();
                    g.pose().translate(e.x + (e.w - 16 * s) / 2f, e.y + (e.h - 16 * s) / 2f);
                    g.pose().scale(s, s);
                    g.item(e.item, 0, 0);
                    g.pose().popMatrix();
                }
                if (!e.text.isEmpty()) drawText(g, font, e, e.text, tc, 1);
            }
            default -> { }
        }
    }

    private static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return String.valueOf((long) Math.rint(v));
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static void drawText(GuiGraphicsExtractor g, Font font, El e, String s, int color, int pad) {
        if (s == null || s.isEmpty()) return;
        float scale = (float) (e.textSize / 8.0);
        List<String> lines = new ArrayList<>(Arrays.asList(s.split("\n", -1)));
        int maxW = (int) ((e.w - 2 * pad - e.padL - e.padR) / scale);
        if (e.wrapped && maxW > 10) {
            List<String> wrapped = new ArrayList<>();
            for (String line : lines) {
                wrapped.addAll(Ui.wrap(font, line, maxW));
            }
            lines = wrapped;
        }
        float lineH = 10 * scale;
        float total = lines.size() * lineH - 2 * scale;
        float y = switch (e.valign) {
            case "top" -> (float) (e.y + pad + e.padT);
            case "bottom" -> (float) (e.y + e.h - pad - e.padB - total);
            default -> (float) (e.y + e.padT + (e.h - e.padT - e.padB - total) / 2f);
        };
        for (String line : lines) {
            String fitted = maxW > 0 ? fit(font, line, Math.max(8, maxW)) : line;
            float tw = textW(font, fitted) * scale;
            float x = switch (e.align) {
                case "left" -> (float) (e.x + pad + e.padL);
                case "right" -> (float) (e.x + e.w - pad - e.padR - tw);
                default -> (float) (e.x + e.padL + (e.w - e.padL - e.padR - tw) / 2f);
            };
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            textOut(g, font, fitted, color);
            g.pose().popMatrix();
            y += lineH;
        }
    }

    private static void drawTextAt(GuiGraphicsExtractor g, Font font, El e, String s, int x, int color, int maxW) {
        drawTextAt(g, font, e, s, x, color, maxW, Integer.MIN_VALUE);
    }

    private static void drawTextAt(GuiGraphicsExtractor g, Font font, El e, String s, int x, int color, int maxW, int forcedY) {
        if (s == null || s.isEmpty()) return;
        float scale = (float) (e.textSize / 8.0);
        String fitted = fit(font, s, Math.max(8, (int) (maxW / scale)));
        float y = forcedY != Integer.MIN_VALUE ? forcedY : e.y + (e.h - 8 * scale) / 2f;
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        textOut(g, font, fitted, color);
        g.pose().popMatrix();
    }

    private static void textOut(GuiGraphicsExtractor g, Font font, String s, int color) {
        if (mcText) g.text(font, s, 0, 0, color, true);
        else Ui.sharp(g, font, s, 0, 0, color, false);
    }

    private static float textW(Font font, String s) { return mcText ? font.width(s) : Ui.widthF(font, s); }

    private static String fit(Font font, String s, int maxW) {
        if (!mcText) return Ui.fit(font, s, maxW);
        if (font.width(s) <= maxW) return s;
        return font.plainSubstrByWidth(s, Math.max(0, maxW - font.width("…"))) + "…";
    }

    private static void drawDropdownList(GuiGraphicsExtractor g, Font font, double[] m) {
        El e = openDropdown;
        dropRowH = Math.max(14, e.h - 2);
        dropX = e.x;
        dropY = e.y + e.h + 1;
        dropW = e.w;
        int h = dropRowH * e.options.length;
        g.fill(dropX, dropY, dropX + dropW, dropY + h, 0xF6141821);
        g.outline(dropX, dropY, dropW, h, argb(e.accent, 0));
        for (int i = 0; i < e.options.length; i++) {
            int ry = dropY + i * dropRowH;
            boolean hov = Ui.inside(m[0], m[1], dropX, ry, dropW, dropRowH);
            if (hov) g.fill(dropX + 1, ry, dropX + dropW - 1, ry + dropRowH, 0xFF2B3346);
            String opt = e.options[i];
            int color = opt.equals(e.selected) ? argb(e.accent, 0) : 0xFFE8EBF2;
            Ui.sharp(g, font, Ui.fit(font, opt, dropW - 8), dropX + 4, ry + (dropRowH - 8) / 2, color, false);
        }
    }

    private static void drawNotifications(GuiGraphicsExtractor g, Font font, double[] vp) {
        List<ServicesApi.Notification> list;
        synchronized (ServicesApi.NOTIFICATIONS) { list = new ArrayList<>(ServicesApi.NOTIFICATIONS); }
        if (list.isEmpty()) return;
        long now = System.currentTimeMillis();
        int y = (int) vp[1] - 34;
        for (int i = list.size() - 1; i >= 0; i--) {
            var n = list.get(i);
            int w = Math.max(120, Math.max(Ui.width(font, n.title()), Ui.width(font, n.text())) + 16);
            w = Math.min(w, 240);
            int h = n.text().isEmpty() ? 18 : 30;
            double appear = Math.min(1, (now - n.start()) / 200.0);
            double vanish = Math.min(1, (n.until() - now) / 300.0);
            int x = (int) (vp[0] - (w + 8) * Math.min(appear, vanish));
            y -= h + 4;
            g.fill(x, y, x + w, y + h, 0xF0141821);
            g.fill(x, y, x + 2, y + h, 0xFF000000 | n.color());
            g.outline(x, y, w, h, 0xFF2E3648);
            Ui.sharp(g, font, Ui.fit(font, n.title(), w - 12), x + 8, y + 5, 0xFFFFFFFF, false);
            if (!n.text().isEmpty()) Ui.sharp(g, font, Ui.fit(font, n.text(), w - 12), x + 8, y + 17, 0xFFB8BFCC, false);
        }
    }

    private static int shade(int rgb, int d) {
        int r = Math.max(0, Math.min(255, ((rgb >> 16) & 0xFF) + d));
        int gg = Math.max(0, Math.min(255, ((rgb >> 8) & 0xFF) + d));
        int b = Math.max(0, Math.min(255, (rgb & 0xFF) + d));
        return (rgb & 0xFF000000) | (r << 16) | (gg << 8) | b;
    }

    // ------------------------------------------------------------------ input (only while the cursor is unlocked)

    private static El topAt(double mx, double my, boolean interactiveOnly) {
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (!e.shown || !at(e, mx, my)) continue;
            if (!clipVisible(e, mx, my)) continue;
            if (!interactiveOnly || e.interactive()) return e;
            if (interactiveOnly && e.bgT < 1 && e.active && !e.cls.equals("ScreenGui")) return null; // an opaque frame blocks what is under it
        }
        return null;
    }

    /** Is the Lua UI point (mx, my) inside e? */
    private static boolean at(El e, double mx, double my) { return Ui.inside(mx * e.k, my * e.k, e.x, e.y, e.w, e.h); }

    private static boolean clipVisible(El e, double mx, double my) {
        for (El p = e.parent; p != null; p = p.parent) {
            if (p.clips && !p.cls.equals("ScreenGui") && !at(p, mx, my)) return false;
        }
        return true;
    }

    private static void updateHover(El now) {
        if (now == hovered) return;
        if (hovered != null) hovered.owner.queue("ui", (double) hovered.id, "leave");
        hovered = now;
        if (now != null) now.owner.queue("ui", (double) now.id, "enter");
    }

    /** True when the click landed on Lua UI (so the screen should not treat it as anything else). */
    private static void dbg(String what, double mx, double my) {
        if (SelfTest.ENABLED) LuaLog.info("selftest", String.format(java.util.Locale.ROOT, "ui %s %.1f %.1f drag=%s pressed=%s", what, mx, my,
            dragging == null ? "-" : dragging.cls, pressed == null ? "-" : pressed.cls));
    }

    static boolean mouseDown(double mx, double my, int button) {
        dbg("down", mx, my);
        if (openDropdown != null) {
            El e = openDropdown;
            if (Ui.inside(mx * e.k, my * e.k, dropX, dropY, dropW, dropRowH * e.options.length)) {
                int i = (int) ((my * e.k - dropY) / dropRowH);
                if (i >= 0 && i < e.options.length) {
                    e.selected = e.options[i];
                    e.owner.queue("ui", (double) e.id, "select", e.selected, (double) (i + 1));
                }
                openDropdown = null;
                return true;
            }
            openDropdown = null;
            if (at(e, mx, my)) return true;
        }
        El top = null;
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (e.shown && e.active && at(e, mx, my) && clipVisible(e, mx, my)
                && (e.interactive() || e.bgT < 1 || e.draggable)) { top = e; break; }
        }
        if (top == null) {
            unfocus(false);
            return false;
        }
        if (focused != null && focused != top) unfocus(false);
        top.owner.queue("ui", (double) top.id, "down", (double) button, mx * top.k - top.x, my * top.k - top.y);
        if (top.interactive()) {
            pressed = top;
            switch (top.cls) {
                case "TextBox" -> focus(top);
                case "Slider" -> { activeSlider = top; slide(top, mx); }
                case "Dropdown" -> openDropdown = top;
                default -> { }
            }
            return true;
        }
        for (El a = top; a != null; a = a.parent) {
            if (a.draggable) {
                dragging = a;
                dragOffX = mx;
                dragOffY = my;
                break;
            }
        }
        return true;
    }

    static void mouseUp(double mx, double my, int button) {
        dbg("up", mx, my);
        El p = pressed;
        pressed = null;
        if (dragging != null) {
            El d = dragging;
            dragging = null;
            d.owner.queue("ui", (double) d.id, "moved", d.pxs, d.pxo, d.pys, d.pyo);
        }
        if (activeSlider != null) {
            activeSlider = null;
        }
        if (p != null && p.shown && at(p, mx, my)) {
            switch (p.cls) {
                case "TextButton", "ImageButton" -> p.owner.queue("ui", (double) p.id, "click", (double) button);
                case "Toggle", "Checkbox" -> {
                    p.value = p.value != 0 ? 0 : 1;
                    p.owner.queue("ui", (double) p.id, "change", p.value != 0);
                }
                default -> { }
            }
        }
        for (El e : DRAWN) {
            if (e.shown && at(e, mx, my)) { e.owner.queue("ui", (double) e.id, "up", (double) button); break; }
        }
    }

    static void mouseDrag(double mx, double my) {
        if (dragging != null) {
            double dx = mx - dragOffX, dy = my - dragOffY;
            dragOffX = mx;
            dragOffY = my;
            dragging.pxo += dx * dragging.k;
            dragging.pyo += dy * dragging.k;
        }
        if (activeSlider != null) slide(activeSlider, mx);
    }

    static boolean scroll(double mx, double my, double amount) {
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (e.cls.equals("ScrollingFrame") && e.shown && at(e, mx, my)) {
                e.scrollY = Math.max(0, Math.min(e.scrollY - amount * 16, Math.max(0, e.contentH - e.h)));
                e.owner.queue("ui", (double) e.id, "scroll", e.scrollY);
                return true;
            }
            if (e.cls.equals("Slider") && e.shown && at(e, mx, my)) {
                double step = e.step > 0 ? e.step : (e.max - e.min) / 100.0;
                setSlider(e, e.value + Math.signum(amount) * step);
                return true;
            }
        }
        return false;
    }

    private static void slide(El e, double mx) {
        double frac = (mx * e.k - e.x - 4) / Math.max(1, e.w - 8);
        setSlider(e, e.min + Math.max(0, Math.min(1, frac)) * (e.max - e.min));
    }

    private static void setSlider(El e, double v) {
        if (e.step > 0) v = e.min + Math.round((v - e.min) / e.step) * e.step;
        v = Math.max(Math.min(e.min, e.max), Math.min(Math.max(e.min, e.max), v));
        if (Math.abs(v - e.value) < 1e-9) return;
        e.value = v;
        e.owner.queue("ui", (double) e.id, "change", v);
    }

    private static void focus(El e) {
        if (focused == e) return;
        if (focused != null) unfocus(false);
        focused = e;
        Minecraft.getInstance().textInputManager().startTextInput(TEXT_OWNER);
        caretBlink = System.currentTimeMillis();
        e.owner.queue("ui", (double) e.id, "focus");
    }

    static void unfocus(boolean enter) {
        El f = focused;
        if (f == null) return;
        focused = null;
        Minecraft.getInstance().textInputManager().stopTextInput(TEXT_OWNER);
        f.owner.queue("ui", (double) f.id, "focuslost", f.text, enter);
    }

    /** Keyboard input for a focused TextBox. Returns true when it was used. */
    static boolean key(int key, boolean ctrl) {
        El f = focused;
        if (f == null) return false;
        switch (key) {
            case InputConstants.KEY_BACKSPACE -> {
                if (!f.text.isEmpty()) {
                    f.text = ctrl ? "" : f.text.substring(0, f.text.offsetByCodePoints(f.text.length(), -1));
                    textChanged(f);
                }
            }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> unfocus(true);
            case InputConstants.KEY_ESCAPE -> unfocus(false);
            case InputConstants.KEY_V -> {
                if (!ctrl) return true;
                String clip = Minecraft.getInstance().keyboardHandler.getClipboard().replace("\r", "").replace("\n", " ");
                f.text = (f.text + clip);
                if (f.text.length() > 1000) f.text = f.text.substring(0, 1000);
                textChanged(f);
            }
            default -> { }
        }
        caretBlink = System.currentTimeMillis();
        return true;
    }

    static boolean typed(String s) {
        El f = focused;
        if (f == null) return false;
        if (f.text.length() < 1000) {
            f.text += s;
            textChanged(f);
        }
        caretBlink = System.currentTimeMillis();
        return true;
    }

    private static void textChanged(El f) {
        f.owner.queue("ui", (double) f.id, "text", f.text);
    }

    static String debugDump() {
        StringBuilder b = new StringBuilder();
        for (El e : ELEMENTS.values()) if (e.cls.equals("Frame") || e.cls.equals("Toggle"))
            b.append(e.cls).append('@').append(e.x).append(',').append(e.y).append(" p=").append(e.pxo).append(',').append(e.pyo).append(" v=").append(e.value).append("; ");
        return b.toString();
    }

    /** Center of the topmost visible TextButton that is not covered, in Lua UI coordinates (self-test). */
    static double[] testButtonCenter() {
        for (El e : DRAWN) {
            if (!e.cls.equals("TextButton") || !e.shown) continue;
            double x = (e.x + e.w / 2.0) / e.k, y = (e.y + e.h / 2.0) / e.k;
            if (topAt(x, y, true) == e) return new double[]{x, y};
        }
        return null;
    }

    static void testClickFirstButton() {
        for (El e : DRAWN) {
            if (e.cls.equals("TextButton") && e.shown) {
                double x = (e.x + e.w / 2.0) / e.k, y = (e.y + e.h / 2.0) / e.k;
                mouseDown(x, y, 1);
                mouseUp(x, y, 1);
                return;
            }
        }
    }

    static void forgetInput() {
        hovered = null;
        pressed = null;
        dragging = null;
        activeSlider = null;
        openDropdown = null;
        unfocus(false);
    }

}
