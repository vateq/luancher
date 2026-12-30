package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
        private List<El> ordered;

        void invalidateOrder() {
            if (parent != null) parent.ordered = null;
        }
        boolean visible = true, enabled = true, draggable, autoButtonColor = true, clips, active = true;
        double pxs, pxo, pys, pyo;
        double sxs, sxo = 100, sys, syo = 100;
        double ax, ay;
        int bg = 0x1A1F2B, border = 0x2E3648, textColor = 0xE8EBF2, accent = Ui.ACCENT & 0xFFFFFF;
        double bgT, textT, textSize = 8;
        int borderPx = 1, z = 1, order;
        final UiText edit;
        String tooltip = "";
        int tabIndex;
        boolean clearOnFocus;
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
        double scrollY, contentH, canvasH;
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
        DrawingTarget adEntity;
        double[] adPoint;
        double studsOffset = 0.5, maxDistance = 256;
        // Computed every frame. x, y, w, h are in the element's own pixels: Lua UI pixels, or Minecraft GUI pixels
        // inside a MinecraftGui (k = how many own pixels one Lua UI pixel is).
        int x, y, w, h;
        double baseX, baseY;
        float k = 1;
        boolean shown;

        El(int id, LuaScript owner, String cls) {
            this.id = id;
            this.owner = owner;
            this.cls = cls;
            edit = cls.equals("TextBox") ? new UiText() : null;
            applyDefaults();
        }

        private void applyDefaults() {
            switch (cls) {
                case "ScreenGui" -> { sxs = 1; sys = 1; sxo = 0; syo = 0; bgT = 1; borderPx = 0; }
                case "BillboardGui" -> { sxo = 100; syo = 30; bgT = 1; borderPx = 0; }
                case "TextLabel" -> { sxo = 100; syo = 16; bgT = 1; borderPx = 0; }
                case "TextButton" -> { sxo = 100; syo = 18; bg = 0x2B3346; text = "Button"; }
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
    private static ScreenLayout.Dropdown drop;
    private static int firstOption, highlighted;
    private static long caretBlink;
    private static int viewWidth, viewHeight;

    // ------------------------------------------------------------------ natives

    static void register(Map<String, LuaApi.Native> n) {
        n.put("uiNew", (sc, l) -> {
            String cls = str(l, 1);
            if (!CLASSES.contains(cls)) throw new IllegalArgumentException("Unknown UI class: " + cls + ". Available: " + String.join(", ", CLASSES));
            if (ELEMENTS.size() >= 5000) throw new IllegalStateException("Too many UI elements (limit 5000)");
            El e = new El(nextId++, sc, cls);
            e.order = orderCounter++;
            ELEMENTS.put(e.id, e);
            return of((double) e.id);
        });
        n.put("uiParent", (sc, l) -> {
            El e = el(sc, l, 1);
            El p = l.isNoneOrNil(2) ? null : el(sc, l, 2);
            for (El a = p; a != null; a = a.parent) if (a == e) throw new IllegalArgumentException("An element cannot be put inside itself");
            e.invalidateOrder();
            if (e.parent != null) e.parent.children.remove(e);
            e.parent = p;
            e.invalidateOrder();
            if (p != null) p.children.add(e);
            else if (!e.cls.equals("ScreenGui") && !e.cls.equals("BillboardGui")) markHidden(e);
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
        n.put("uiDestroy", (sc, l) -> {
            // A Destroying callback can already have destroyed this element through an ancestor.
            El element = ELEMENTS.get((int) l.toNumber(1));
            if (element != null && element.owner == sc) destroy(element);
            return NONE;
        });
        n.put("uiAbsolute", (sc, l) -> {
            El e = el(sc, l, 1);
            return of((double) e.x, (double) e.y, (double) e.w, (double) e.h, e.shown);
        });
        // uiFocused(id) returns whether this control owns keyboard focus.
        n.put("uiFocused", (sc, l) -> of(focused == el(sc, l, 1)));
        // uiSelection(id[, anchor, cursor]) reads or updates one-based code point positions and selected text.
        n.put("uiSelection", (sc, l) -> {
            El e = el(sc, l, 1);
            if (e.edit == null) throw new IllegalArgumentException("Expected a TextBox");
            if (!l.isNoneOrNil(2)) {
                int a = e.edit.anchor, c = e.edit.caret;
                e.edit.select(e.text, insertion(l.toNumber(2)), insertion(l.toNumber(3)));
                selectionChanged(e, a, c);
            }
            return of(e.edit.start(e.text), e.edit.position(e.text), e.edit.selection(e.text));
        });
        n.put("uiFocus", (sc, l) -> {
            El e = el(sc, l, 1);
            if (l.toBoolean(2)) focus(e); else if (focused == e) unfocus(false);
            return NONE;
        });
        n.put("uiSetOptions", (sc, l) -> {
            El e = el(sc, l, 1);
            String s = str(l, 2);
            // An empty string encodes both an empty list and a single empty label on older clients.
            e.options = s.isEmpty() && (l.isNoneOrNil(3) || l.toNumber(3) == 0) ? new String[0] : s.split("\n", -1);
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

    private static int insertion(double n) {
        if (!(n >= 1 && n <= Integer.MAX_VALUE && n == (int) n)) throw new IllegalArgumentException("Expected a positive text position");
        return (int) n;
    }

    private static int color(double v) { return ((int) v) & 0xFFFFFF; }

    private static void set(El e, String key, party.iroiro.luajava.Lua l, int i) {
        switch (key) {
            case "Visible" -> { e.visible = l.toBoolean(i); if (!e.visible) markHidden(e); }
            case "Enabled" -> { e.enabled = l.toBoolean(i); if (!e.enabled) markHidden(e); }
            case "Active" -> {
                e.active = l.toBoolean(i);
                if (!e.active) releaseInput(e);
            }
            case "TabIndex" -> e.tabIndex = (int) l.toNumber(i);
            case "Tooltip" -> e.tooltip = TextLayout.limit(str(l, i), 1024);
            case "ClearTextOnFocus" -> e.clearOnFocus = l.toBoolean(i);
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
            case "ZIndex", "DisplayOrder" -> { e.z = (int) l.toNumber(i); e.invalidateOrder(); }
            case "LayoutOrder" -> { e.order = (int) l.toNumber(i); e.invalidateOrder(); }
            case "Text" -> {
                String text = str(l, i);
                if (e.edit != null && !text.equals(e.text)) {
                    e.edit.move(text.length(), false);
                    e.edit.scroll = 0;
                }
                e.text = text;
            }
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
            case "CanvasHeight" -> e.canvasH = canvasHeight(l.toNumber(i));
            case "ShowOn" -> e.showOn = str(l, i).toLowerCase(Locale.ROOT);
            case "Style" -> e.style = str(l, i).toLowerCase(Locale.ROOT);
            case "AdorneeEntity" -> { e.adEntity = DrawingTarget.capture((int) l.toNumber(i)); e.adPoint = null; }
            case "AdorneePoint" -> { e.adEntity = null; e.adPoint = new double[]{l.toNumber(i), l.toNumber(i + 1), l.toNumber(i + 2)}; }
            case "AdorneeNone" -> { e.adEntity = null; e.adPoint = null; }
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
        e.invalidateOrder();
        if (e.parent != null) e.parent.children.remove(e);
        e.parent = null;
        ELEMENTS.remove(e.id);
        DRAWN.remove(e);
        if (hovered == e) hovered = null;
        releaseInput(e);
    }

    static boolean owns(LuaScript s) {
        for (El e : ELEMENTS.values()) if (e.owner == s) return true;
        return false;
    }

    static void removeOwnedBy(LuaScript s) {
        // Parent and child must have the same owner. Bulk removal also handles deeply nested UI
        // without recursive destruction or scanning the entire draw list for each element.
        if (ELEMENTS.isEmpty()) return;
        DRAWN.removeIf(e -> e.owner == s);
        ELEMENTS.values().removeIf(e -> {
            if (e.owner != s) return false;
            e.parent = null;
            e.children.clear();
            e.ordered = null;
            return true;
        });
        if (hovered != null && hovered.owner == s) hovered = null;
        if (pressed != null && pressed.owner == s) pressed = null;
        if (dragging != null && dragging.owner == s) dragging = null;
        if (activeSlider != null && activeSlider.owner == s) activeSlider = null;
        if (openDropdown != null && openDropdown.owner == s) openDropdown = null;
        if (focused != null && focused.owner == s) unfocus(false);
    }

    static boolean hasFocusedTextBox() { return focused != null && focused.edit != null; }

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
        ClientFeature.UI.accept(g, UiApi::drawContents);
    }

    private static void drawContents(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        DRAWN.clear();
        if (ELEMENTS.isEmpty() && Billboards.TAGS.isEmpty()) {
            synchronized (ServicesApi.NOTIFICATIONS) { if (ServicesApi.NOTIFICATIONS.isEmpty()) return; }
        }
        float f = factor();
        double[] vp = viewport();
        viewWidth = (int) vp[0];
        viewHeight = (int) vp[1];
        boolean cursor = mc.gui.screen() != null && !(mc.gui.screen() instanceof ScaledScreen);
        double[] m = mouse();
        g.pose().pushMatrix();
        try {
            g.pose().scale(f, f);
            List<El> roots = new ArrayList<>();
            for (El e : ELEMENTS.values()) if ((e.cls.equals("ScreenGui") || e.cls.equals("BillboardGui")) && e.parent == null) roots.add(e);
            Billboards.draw(g);
            roots.sort(BY_LAYER);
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
                if (own) g.pose().pushMatrix();
                try {
                    if (own) g.pose().scale(1 / f, 1 / f);
                    if (r.cls.equals("BillboardGui")) drawElement(g, mc.font, r, cursor);
                    drawChildren(g, mc.font, r, cursor);
                } finally { if (own) g.pose().popMatrix(); }
            }
            if (openDropdown != null && openDropdown.shown) {
                float k = openDropdown.k;
                if (k != 1) g.pose().pushMatrix();
                try {
                    if (k != 1) g.pose().scale(1 / k, 1 / k);
                    mcText = minecraftStyle(openDropdown);
                    drawDropdownList(g, mc.font, m[0] * k, m[1] * k, (int) (vp[0] * k), (int) (vp[1] * k));
                } finally { if (k != 1) g.pose().popMatrix(); }
            }
            drawNotifications(g, mc.font, vp);
            if (cursor && !capturing() && openDropdown == null) drawTooltip(g, mc.font, m);
        } finally { g.pose().popMatrix(); }
        updateHover(cursor ? interactiveAt(m[0], m[1]) : null);
    }

    /** Puts a BillboardGui centered above its entity or point. false = not visible now. */
    private static boolean placeBillboard(Minecraft mc, El r, double[] vp) {
        if (mc.level == null || mc.player == null) return false;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double x, y, z;
        if (r.adEntity != null) {
            var ent = r.adEntity.resolve(mc.level);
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

    private static void releaseInput(El e) {
        if (focused == e) unfocus(false);
        if (openDropdown == e) openDropdown = null;
        if (pressed == e) pressed = null;
        if (dragging == e) dragging = null;
        if (activeSlider == e) activeSlider = null;
    }

    private static void markHidden(El e) {
        e.shown = false;
        releaseInput(e);
        for (El c : e.children) markHidden(c);
    }

    private static final Comparator<El> BY_ORDER = Comparator.comparingInt(e -> e.order);
    private static final Comparator<El> BY_LAYER = Comparator.comparingInt((El e) -> e.z).thenComparing(BY_ORDER);

    private static List<El> sortedChildren(El p, boolean layout) {
        if (p.children.size() < 2) return p.children;
        if (p.ordered == null) {
            var list = new ArrayList<>(p.children);
            list.sort(layout ? BY_ORDER : BY_LAYER);
            p.ordered = list;
        }
        return p.ordered;
    }

    static double canvasHeight(double height) {
        if (!(height >= 0 && height <= 100_000_000))
            throw new IllegalArgumentException("Expected CanvasHeight between 0 and 100000000");
        return height;
    }

    static double clampScroll(double offset, double canvas, double height) {
        return Double.isFinite(offset) ? Math.max(0, Math.min(offset, Math.max(0, canvas - height))) : 0;
    }

    static void drawChildren(GuiGraphicsExtractor g, Font font, El p, boolean cursor) {
        if (p.children.isEmpty() && !p.cls.equals("ScrollingFrame")) return;
        El layout = null;
        for (El c : p.children) if (c.cls.equals("UIListLayout")) layout = c;
        double cursorPos = 0;
        double maxExtent = 0;
        int scroll = p.cls.equals("ScrollingFrame") ? (int) p.scrollY : 0;
        boolean clip = p.clips && !p.cls.equals("ScreenGui");
        if (clip) g.enableScissor(p.x, p.y, p.x + p.w, p.y + p.h);
        try {
            // UIPadding shrinks the area the children are placed in.
            double px0 = p.x + p.padL, py0 = p.y + p.padT, pw = Math.max(0, p.w - p.padL - p.padR), ph = Math.max(0, p.h - p.padT - p.padB);
            for (El c : sortedChildren(p, layout != null)) {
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
                    c.baseX = px0 + c.pxs * pw - c.ax * c.w;
                    c.baseY = py0 + c.pys * ph - c.ay * c.h - scroll;
                    c.x = (int) Math.round(c.baseX + c.pxo);
                    c.y = (int) Math.round(c.baseY + c.pyo);
                }
                if (c.draggable && layout == null) {
                    c.x = ScreenLayout.clampWindow(c.x, c.w, (int) (viewWidth * c.k));
                    c.y = ScreenLayout.clampWindow(c.y, c.h, (int) (viewHeight * c.k));
                }
                maxExtent = Math.max(maxExtent, c.y + scroll + c.h - p.y + p.padB);
                c.shown = true;
                drawElement(g, font, c, cursor);
                if (c == focused && c.edit == null) g.outline(c.x, c.y, c.w, c.h, argb(c.accent, 0));
                drawChildren(g, font, c, cursor);
            }
        } finally { if (clip) g.disableScissor(); }
        p.contentH = p.canvasH > 0 ? p.canvasH : maxExtent;
        if (p.cls.equals("ScrollingFrame")) {
            double clamped = clampScroll(p.scrollY, p.contentH, p.h);
            if (clamped != p.scrollY) {
                p.scrollY = clamped;
                p.owner.queue("ui", (double) p.id, "scroll", clamped);
            }
            if (p.contentH > p.h) {
                int barH = Math.max(10, (int) (p.h * (p.h / p.contentH)));
                int barY = p.y + (int) ((p.h - barH) * (p.scrollY / Math.max(1, p.contentH - p.h)));
                g.fill(p.x + p.w - 3, barY, p.x + p.w - 1, barY + barH, 0xA0FFFFFF);
            }
        }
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
                drawTextBox(g, font, e, argb(0xE0E0E0, e.textT), 0x707070);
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

    private static void drawElement(GuiGraphicsExtractor g, Font font, El e, boolean cursor) {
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
            case "TextBox" -> drawTextBox(g, font, e, tc, 0x8B93A7);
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
                    try {
                        g.pose().translate(e.x + (e.w - 16 * s) / 2f, e.y + (e.h - 16 * s) / 2f);
                        g.pose().scale(s, s);
                        g.item(e.item, 0, 0);
                    } finally { g.pose().popMatrix(); }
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

    private static float fieldOffset(Font font, El e, float scale) {
        float width = Math.max(0, (float) (e.w - 8 - e.padL - e.padR) / scale - 1);
        return e.edit.align(width, textW(font, e.text), textW(font, e.text.substring(0, e.edit.caret)), e.align);
    }

    private static void drawTextBox(GuiGraphicsExtractor g, Font font, El e, int color, int hint) {
        if (focused != e) {
            if (e.text.isEmpty()) drawText(g, font, e, e.placeholder, argb(hint, e.textT), 4);
            else drawText(g, font, e, e.text, color, 4);
            return;
        }
        int x = e.x + 4 + (int) e.padL, right = e.x + e.w - 4 - (int) e.padR;
        if (right <= x || e.h <= 0) return;
        float scale = (float) (e.textSize / 8.0);
        float y = textTop(e, 4, 8 * scale);
        g.enableScissor(x, e.y, right, e.y + e.h);
        try {
            g.pose().pushMatrix();
            try {
                g.pose().translate(x + fieldOffset(font, e, scale) * scale, y);
                g.pose().scale(scale, scale);
                int caret = Math.round(textW(font, e.text.substring(0, e.edit.caret)));
                if (e.edit.caret != e.edit.anchor) {
                    int anchor = Math.round(textW(font, e.text.substring(0, e.edit.anchor)));
                    g.fill(Math.min(caret, anchor), -1, Math.max(caret, anchor), 9, argb(e.accent, 0.4));
                }
                textOut(g, font, e.text, color);
                if ((System.currentTimeMillis() - caretBlink) % 1000 < 500) g.fill(caret, -1, caret + 1, 9, color);
            } finally { g.pose().popMatrix(); }
        } finally { g.disableScissor(); }
    }

    private static void placeCaret(El e, double mx, boolean extend) {
        Font font = Minecraft.getInstance().font;
        mcText = minecraftStyle(e);
        int a = e.edit.anchor, c = e.edit.caret;
        float scale = (float) (e.textSize / 8.0);
        double x = (mx * e.k - e.x - 4 - (int) e.padL) / scale - fieldOffset(font, e, scale);
        e.edit.move(UiText.hit(e.text, x, s -> textW(font, s)), extend);
        selectionChanged(e, a, c);
    }

    private static float textTop(El e, int pad, float total) {
        return switch (e.valign) {
            case "top" -> (float) (e.y + pad + e.padT);
            case "bottom" -> (float) (e.y + e.h - pad - e.padB - total);
            default -> (float) (e.y + e.padT + (e.h - e.padT - e.padB - total) / 2f);
        };
    }

    private static void drawText(GuiGraphicsExtractor g, Font font, El e, String s, int color, int pad) {
        if (s == null || s.isEmpty()) return;
        float scale = (float) (e.textSize / 8.0);
        int maxW = (int) ((e.w - 2 * pad - e.padL - e.padR) / scale);
        if (maxW <= 0) return;
        if (!e.wrapped && s.indexOf('\n') < 0) {
            drawLine(g, font, e, s, color, pad, scale, maxW, textTop(e, pad, 8 * scale));
            return;
        }
        List<String> lines = Arrays.asList(s.split("\n", -1));
        if (e.wrapped && maxW > 10) {
            List<String> wrapped = new ArrayList<>();
            for (String line : lines) {
                wrapped.addAll(Ui.wrap(font, line, maxW));
            }
            lines = wrapped;
        }
        float lineH = 10 * scale;
        float total = lines.size() * lineH - 2 * scale;
        float y = textTop(e, pad, total);
        for (String line : lines) {
            drawLine(g, font, e, line, color, pad, scale, maxW, y);
            y += lineH;
        }
    }

    private static void drawLine(GuiGraphicsExtractor g, Font font, El e, String line, int color, int pad,
                                 float scale, int maxW, float y) {
        String fitted = line;
        // Bound the prefix probes for very long unwrapped script strings.
        float width = line.length() > 64 ? Float.POSITIVE_INFINITY : textW(font, line);
        if (width > maxW) {
            fitted = fit(font, line, maxW);
            width = textW(font, fitted);
        }
        float tw = width * scale;
        float x = switch (e.align) {
            case "left" -> (float) (e.x + pad + e.padL);
            case "right" -> (float) (e.x + e.w - pad - e.padR - tw);
            default -> (float) (e.x + e.padL + (e.w - e.padL - e.padR - tw) / 2f);
        };
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            textOut(g, font, fitted, color);
        } finally { g.pose().popMatrix(); }
    }

    private static void drawTextAt(GuiGraphicsExtractor g, Font font, El e, String s, int x, int color, int maxW) {
        drawTextAt(g, font, e, s, x, color, maxW, Integer.MIN_VALUE);
    }

    private static void drawTextAt(GuiGraphicsExtractor g, Font font, El e, String s, int x, int color, int maxW, int forcedY) {
        if (s == null || s.isEmpty()) return;
        float scale = (float) (e.textSize / 8.0);
        String fitted = fit(font, s, (int) (maxW / scale));
        float y = forcedY != Integer.MIN_VALUE ? forcedY : e.y + (e.h - 8 * scale) / 2f;
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            textOut(g, font, fitted, color);
        } finally { g.pose().popMatrix(); }
    }

    private static void textOut(GuiGraphicsExtractor g, Font font, String s, int color) {
        if (mcText) g.text(font, s, 0, 0, color, true);
        else Ui.sharp(g, font, s, 0, 0, color, false);
    }

    private static float textW(Font font, String s) { return mcText ? font.width(s) : Ui.widthF(font, s); }

    private static String fit(Font font, String s, int maxW) {
        return TextLayout.fit(s, maxW, part -> textW(font, part));
    }

    private static void drawDropdownList(GuiGraphicsExtractor g, Font font, double mx, double my, int vw, int vh) {
        El e = openDropdown;
        drop = ScreenLayout.dropdown(vw, vh, e.x, e.y, e.w, e.h, e.options.length);
        if (drop.count() == 0) return;
        highlighted = Math.clamp(highlighted, 0, e.options.length - 1);
        firstOption = drop.reveal(firstOption, highlighted, e.options.length);
        int x = drop.x(), y = drop.y(), w = drop.width(), h = drop.height();
        g.fill(x, y, x + w, y + h, 0xF6141821);
        g.outline(x, y, w, h, argb(e.accent, 0));
        for (int i = firstOption; i < firstOption + drop.count(); i++) {
            int ry = y + (i - firstOption) * drop.row();
            if (Ui.inside(mx, my, x, ry, w, drop.row()) || i == highlighted)
                g.fill(x + 1, ry, x + w - 1, ry + drop.row(), 0xFF2B3346);
            String opt = e.options[i];
            int color = opt.equals(e.selected) ? argb(e.accent, 0) : 0xFFE8EBF2;
            String label = fit(font, opt, w - 10);
            if (mcText) g.text(font, label, x + 4, ry + (drop.row() - 8) / 2, color, true);
            else Ui.sharp(g, font, label, x + 4, ry + (drop.row() - 8) / 2, color, false);
        }
        if (drop.count() < e.options.length) {
            int bar = Math.min(h, Math.max(3, (int) ((long) h * drop.count() / e.options.length)));
            int pos = y + (int) ((long) (h - bar) * firstOption / (e.options.length - drop.count()));
            g.fill(x + w - 3, pos, x + w - 1, pos + bar, argb(e.accent, 0));
        }
    }

    private static boolean overOptions(double mx, double my) {
        return drop != null && Ui.inside(mx * openDropdown.k, my * openDropdown.k, drop.x(), drop.y(), drop.width(), drop.height());
    }

    private static void selectOption(int i) {
        El e = openDropdown;
        openDropdown = null;
        if (i < 0 || i >= e.options.length) return;
        e.selected = e.options[i];
        e.owner.queue("ui", (double) e.id, "select", e.selected, (double) (i + 1));
    }

    static void drawTooltip(GuiGraphicsExtractor g, Font font, double[] mouse) {
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (!e.shown || !at(e, mouse[0], mouse[1]) || !clipVisible(e, mouse[0], mouse[1])) continue;
            if (e.tooltip.isEmpty()) {
                if (e.interactive() || e.bgT < 1) return;
                continue;
            }
            int room = Math.min(230, viewWidth - 12);
            if (room < 1 || viewHeight < 16) return;
            var lines = Ui.wrap(font, e.tooltip, room);
            int count = Math.min(lines.size(), (viewHeight - 6) / 10);
            int w = 0;
            for (int row = 0; row < count; row++) w = Math.max(w, Ui.width(font, lines.get(row)));
            w = Math.min(room, w) + 10;
            int h = count * 10 + 6;
            int x = Math.clamp((int) mouse[0] + 8, 0, viewWidth - w);
            int y = (int) mouse[1] + 12;
            if (y + h > viewHeight) y = Math.max(0, (int) mouse[1] - h - 4);
            Ui.panel(g, x, y, w, h, 0xFA111621);
            for (int row = 0; row < count; row++) {
                String line = lines.get(row);
                if (row == count - 1 && count < lines.size()) line += "...";
                Ui.text(g, font, Ui.fit(font, line, room), x + 5, y + 4 + row * 10, Ui.TEXT);
            }
            return;
        }
    }

    private static void drawNotifications(GuiGraphicsExtractor g, Font font, double[] vp) {
        List<ServicesApi.Notification> list;
        synchronized (ServicesApi.NOTIFICATIONS) {
            if (ServicesApi.NOTIFICATIONS.isEmpty()) return;
            list = new ArrayList<>(ServicesApi.NOTIFICATIONS);
        }
        long now = System.currentTimeMillis();
        int y = (int) vp[1] - 34;
        for (int i = list.size() - 1; i >= 0; i--) {
            var n = list.get(i);
            int w = Math.max(120, Math.max(Ui.width(font, n.title()), Ui.width(font, n.text())) + 16);
            w = Math.max(1, Math.min(w, Math.min(240, (int) vp[0] - 16)));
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

    private static El topAt(double mx, double my) {
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (e.shown && e.active && at(e, mx, my) && clipVisible(e, mx, my)
                && (e.interactive() || e.bgT < 1 || e.draggable)) return e;
        }
        return null;
    }

    private static El interactiveAt(double mx, double my) {
        El e = topAt(mx, my);
        return e != null && e.interactive() ? e : null;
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

    /** True when the click landed on Lua UI. */
    static boolean mouseDown(double mx, double my, int button) {
        if (openDropdown != null) {
            El e = openDropdown;
            if (overOptions(mx, my)) {
                selectOption(firstOption + (int) ((my * e.k - drop.y()) / drop.row()));
                return true;
            }
            openDropdown = null;
            if (at(e, mx, my)) return true;
        }
        El top = topAt(mx, my);
        if (top == null) {
            unfocus(false);
            return false;
        }
        if (focused != null && focused != top) unfocus(false);
        top.owner.queue("ui", (double) top.id, "down", (double) button, mx * top.k - top.x, my * top.k - top.y);
        if (top.interactive()) {
            pressed = top;
            focus(top);
            switch (top.cls) {
                case "TextBox" -> placeCaret(top, mx, false);
                case "Slider" -> { activeSlider = top; slide(top, mx); }
                case "Dropdown" -> openOptions(top);
                default -> { }
            }
            return true;
        }
        for (El a = top; a != null; a = a.parent) {
            if (a.draggable) {
                dragging = a;
                dragOffX = mx * a.k - a.x;
                dragOffY = my * a.k - a.y;
                break;
            }
        }
        return true;
    }

    static void mouseUp(double mx, double my, int button) {
        El p = pressed;
        pressed = null;
        if (dragging != null) {
            El d = dragging;
            dragging = null;
            d.owner.queue("ui", (double) d.id, "moved", d.pxs, d.pxo, d.pys, d.pyo);
        }
        activeSlider = null;
        El top = topAt(mx, my);
        if (top == null) return;
        if (top == p && p.enabled) activate(p, button);
        top.owner.queue("ui", (double) top.id, "up", (double) button);
    }

    private static void openOptions(El e) {
        openDropdown = e;
        drop = null;
        firstOption = 0;
        highlighted = Math.max(0, Arrays.asList(e.options).indexOf(e.selected));
    }

    private static void activate(El e, int button) {
        switch (e.cls) {
            case "TextButton", "ImageButton" -> e.owner.queue("ui", (double) e.id, "click", (double) button);
            case "Toggle", "Checkbox" -> {
                e.value = e.value != 0 ? 0 : 1;
                e.owner.queue("ui", (double) e.id, "change", e.value != 0);
            }
        }
    }

    static void mouseDrag(double mx, double my) {
        if (dragging != null) {
            El d = dragging;
            d.pxo = ScreenLayout.clampWindow((int) Math.round(mx * d.k - dragOffX), d.w, (int) (viewWidth * d.k)) - d.baseX;
            d.pyo = ScreenLayout.clampWindow((int) Math.round(my * d.k - dragOffY), d.h, (int) (viewHeight * d.k)) - d.baseY;
        }
        if (pressed != null && pressed.edit != null && pressed == focused) placeCaret(pressed, mx, true);
        if (activeSlider != null) slide(activeSlider, mx);
    }

    static boolean scroll(double mx, double my, double amount) {
        if (openDropdown != null && overOptions(mx, my)) {
            firstOption = ScreenLayout.scroll(firstOption, -(int) Math.signum(amount) * 3, openDropdown.options.length, drop.count());
            highlighted = firstOption;
            return true;
        }
        for (int i = DRAWN.size() - 1; i >= 0; i--) {
            El e = DRAWN.get(i);
            if (!e.shown || !at(e, mx, my) || !clipVisible(e, mx, my)) continue;
            if (e.cls.equals("ScrollingFrame")) {
                e.scrollY = Math.max(0, Math.min(e.scrollY - amount * 16, Math.max(0, e.contentH - e.h)));
                e.owner.queue("ui", (double) e.id, "scroll", e.scrollY);
                return true;
            }
            if (e.cls.equals("Slider") && e.active && e.enabled) {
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

    static boolean hasFocus() { return focused != null || openDropdown != null; }

    private static boolean focusable(El e) {
        if (!e.active || !e.interactive()) return false;
        for (El p = e; p != null; p = p.parent) if (!p.visible || !p.enabled) return false;
        return true;
    }

    private static void focus(El e) {
        if (focused == e || !focusable(e)) return;
        unfocus(false);
        focused = e;
        if (e.edit != null) {
            Minecraft.getInstance().textInputManager().startTextInput(TEXT_OWNER);
            caretBlink = System.currentTimeMillis();
            if (e.clearOnFocus && !e.text.isEmpty()) {
                int a = e.edit.anchor, c = e.edit.caret;
                e.edit.move(0, false);
                updateText(e, "", a, c);
            }
        }
        e.owner.queue("ui", (double) e.id, "focus");
    }

    static void unfocus(boolean enter) {
        El f = focused;
        if (f == null) return;
        focused = null;
        if (openDropdown == f) openDropdown = null;
        if (f.edit != null) Minecraft.getInstance().textInputManager().stopTextInput(TEXT_OWNER);
        f.owner.queue("ui", (double) f.id, "focuslost", f.text, enter);
    }

    private static boolean tab(boolean reverse) {
        List<El> controls = new ArrayList<>();
        outer: for (El e : DRAWN) {
            if (!e.shown || e.tabIndex < 0 || !focusable(e) || e.w <= 0 || e.h <= 0) continue;
            for (El p = e.parent; p != null; p = p.parent) {
                if (!p.clips) continue;
                if (e.x >= p.x + p.w || e.x + e.w <= p.x) continue outer;
                if (!p.cls.equals("ScrollingFrame") && (e.y >= p.y + p.h || e.y + e.h <= p.y)) continue outer;
            }
            controls.add(e);
        }
        if (controls.isEmpty()) return false;
        controls.sort(Comparator.comparingInt(e -> e.tabIndex)); // stable within a tab group
        int i = controls.indexOf(focused);
        El next = controls.get(i < 0 ? (reverse ? controls.size() - 1 : 0)
            : Math.floorMod(i + (reverse ? -1 : 1), controls.size()));
        openDropdown = null;
        focus(next);
        double y = next.y;
        for (El p = next.parent; p != null; p = p.parent) {
            if (!p.cls.equals("ScrollingFrame")) continue;
            double offset = y < p.y ? y - p.y : Math.max(0, y + next.h - p.y - p.h);
            double scroll = clampScroll(p.scrollY + offset, p.contentH, p.h);
            if (scroll != p.scrollY) {
                y -= scroll - p.scrollY;
                p.scrollY = scroll;
                p.owner.queue("ui", (double) p.id, "scroll", scroll);
            }
        }
        return true;
    }

    static boolean key(int key, boolean ctrl, boolean shift) {
        if (key == InputConstants.KEY_TAB) return tab(shift);
        if (openDropdown != null) {
            int count = openDropdown.options.length, page = drop == null ? 1 : Math.max(1, drop.count());
            switch (key) {
                case InputConstants.KEY_ESCAPE -> openDropdown = null;
                case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> selectOption(highlighted);
                case InputConstants.KEY_HOME -> highlighted = 0;
                case InputConstants.KEY_END -> highlighted = Math.max(0, count - 1);
                case InputConstants.KEY_UP -> highlighted = ScreenLayout.scroll(highlighted, -1, count, 1);
                case InputConstants.KEY_DOWN -> highlighted = ScreenLayout.scroll(highlighted, 1, count, 1);
                case InputConstants.KEY_PAGEUP -> highlighted = ScreenLayout.scroll(highlighted, -page, count, 1);
                case InputConstants.KEY_PAGEDOWN -> highlighted = ScreenLayout.scroll(highlighted, page, count, 1);
                default -> { return false; }
            }
            return true;
        }
        El f = focused;
        if (f == null) return false;
        if (key == InputConstants.KEY_ESCAPE) { unfocus(false); return true; }
        boolean enter = key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER;
        if (f.edit == null) {
            if (enter || key == InputConstants.KEY_SPACE) {
                if (f.cls.equals("Dropdown")) openOptions(f);
                else activate(f, 1);
                return true;
            }
            if (f.cls.equals("Slider") && (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT)) {
                double step = f.step > 0 ? f.step : (f.max - f.min) / 100.0;
                setSlider(f, f.value + (key == InputConstants.KEY_LEFT ? -step : step));
                return true;
            }
            return false;
        }
        if (enter) { unfocus(true); return true; }
        int a = f.edit.anchor, c = f.edit.caret;
        String next = f.text;
        switch (key) {
            case InputConstants.KEY_BACKSPACE, InputConstants.KEY_DELETE ->
                next = f.edit.delete(f.text, key == InputConstants.KEY_DELETE, ctrl);
            case InputConstants.KEY_LEFT, InputConstants.KEY_RIGHT ->
                f.edit.arrow(f.text, key == InputConstants.KEY_RIGHT, shift, ctrl);
            case InputConstants.KEY_HOME -> f.edit.move(0, shift);
            case InputConstants.KEY_END -> f.edit.move(f.text.length(), shift);
            case InputConstants.KEY_A -> { if (ctrl) { f.edit.anchor = 0; f.edit.caret = f.text.length(); } }
            case InputConstants.KEY_C, InputConstants.KEY_X -> {
                if (ctrl && a != c) {
                    Minecraft.getInstance().keyboardHandler.setClipboard(f.edit.selection(f.text));
                    if (key == InputConstants.KEY_X) next = f.edit.replace(f.text, "");
                }
            }
            case InputConstants.KEY_V -> {
                if (ctrl) {
                    String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                    if (!clip.isEmpty()) next = f.edit.replace(f.text, clip);
                }
            }
            default -> { return true; }
        }
        updateText(f, next, a, c);
        return true;
    }

    static boolean typed(String s) {
        El f = focused;
        if (f == null || f.edit == null) return false;
        int a = f.edit.anchor, c = f.edit.caret;
        updateText(f, f.edit.replace(f.text, s), a, c);
        return true;
    }

    private static void updateText(El e, String next, int a, int c) {
        if (!e.text.equals(next)) {
            e.text = next;
            e.owner.queue("ui", (double) e.id, "text", next);
        }
        selectionChanged(e, a, c);
    }

    private static void selectionChanged(El e, int a, int c) {
        if (a == e.edit.anchor && c == e.edit.caret) return;
        caretBlink = System.currentTimeMillis();
        e.owner.queue("ui", (double) e.id, "caret", a != e.edit.anchor, c != e.edit.caret);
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
