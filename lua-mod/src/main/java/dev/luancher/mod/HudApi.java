package dev.luancher.mod;

import dev.luancher.mod.mixin.BossOverlayAccessor;
import dev.luancher.mod.mixin.HudAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.BossEvent;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * Data from the HUD and the scoreboard (sidebar, boss bars, action bar, title, objectives, teams), local copies of
 * them (a script's own sidebar, boss bars, titles), and switches to hide each HUD part. Nothing here sends packets.
 */
public final class HudApi {
    private HudApi() {}

    public static volatile boolean hideSidebar, hideBossBars, hideActionBar, hideTitle;
    private static final String LOCAL_SIDEBAR = "luancher_sidebar";
    private static final LocalLayers<Boolean> sidebarHidden = new LocalLayers<>(), barsHidden = new LocalLayers<>(),
        actionHidden = new LocalLayers<>(), titleHidden = new LocalLayers<>();
    private static final LocalLayers<Sidebar> sidebars = new LocalLayers<>();
    private static Objective localSidebar, sidebarBefore;
    private static Scoreboard sidebarBoard;
    private static final LocalLayers<Title> titles = new LocalLayers<>();
    private static Title titleBefore;
    private static final Map<UUID, LocalBar> LOCAL_BARS = new LinkedHashMap<>();

    private record Sidebar(String title, String[] lines, int topScore) {
        static Sidebar parse(String title, String text) {
            if (text.isEmpty()) return new Sidebar(title, new String[0], 0);
            String[] lines = text.split("\n", 16);
            int count = lines.length;
            if (count > 15) {
                for (int i = 0; i < lines[15].length(); i++) if (lines[15].charAt(i) == '\n') count++;
                lines = java.util.Arrays.copyOf(lines, 15);
            }
            return new Sidebar(title, lines, count);
        }
    }
    private record Title(Component text, Component subtitle, int remaining, int fadeIn, int stay, int fadeOut, int tick) {
        static Title read() {
            var h = hud();
            return new Title(h.luancher$title(), h.luancher$subtitle(), h.luancher$titleTime(),
                h.luancher$titleFadeIn(), h.luancher$titleStay(), h.luancher$titleFadeOut(), mc().gui.hud.getGuiTicks());
        }

        int left() { return Math.max(0, remaining - (mc().gui.hud.getGuiTicks() - tick)); }

        boolean current() {
            var h = hud();
            if (h.luancher$titleFadeIn() != fadeIn || h.luancher$titleStay() != stay || h.luancher$titleFadeOut() != fadeOut)
                return false;
            if (left() == 0 && h.luancher$title() == null && h.luancher$subtitle() == null) return true;
            return h.luancher$title() == text && h.luancher$subtitle() == subtitle;
        }

        void restore() {
            var h = mc().gui.hud;
            h.clearTitles();
            h.setTimes(fadeIn, stay, fadeOut);
            if (left() > 0 && text != null) {
                h.setSubtitle(subtitle);
                h.setTitle(text);
                hud().luancher$setTitleTime(left());
            } else if (text == null && subtitle != null) h.setSubtitle(subtitle);
        }
    }

    private static void beforeTitle() {
        if (titles.empty() || !titles.get(null).current()) {
            titles.clear();
            titleBefore = Title.read();
        }
    }

    private static final class LocalBar {
        final LerpingBossEvent event;
        LuaScript creator, removedBy;
        final LocalLayers<Component> names = new LocalLayers<>();
        final LocalLayers<Float> progress = new LocalLayers<>();
        final LocalLayers<BossEvent.BossBarColor> colors = new LocalLayers<>();
        final LocalLayers<BossEvent.BossBarOverlay> overlays = new LocalLayers<>();

        LocalBar(LuaScript owner, LerpingBossEvent e, float amount) {
            creator = owner;
            event = e;
            names.put(null, e.getName());
            progress.put(null, amount);
            colors.put(null, e.getColor());
            overlays.put(null, e.getOverlay());
        }

        boolean end(LuaScript sc, boolean success) {
            UUID id = event.getId();
            if (sc == null || (creator == sc && !success)) {
                bars().remove(id, event);
                return true;
            }
            if (creator == sc) creator = null;
            if (removedBy == sc) {
                if (success || bars().putIfAbsent(id, event) != null) return true;
                removedBy = null;
            }
            if (removedBy == null && bars().get(id) != event) return true;
            if (names.end(sc, success)) event.setName(names.get(null));
            if (progress.end(sc, success)) event.setProgress(progress.get(0f));
            if (colors.end(sc, success)) event.setColor(colors.get(null));
            if (overlays.end(sc, success)) event.setOverlay(overlays.get(null));
            return false;
        }
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }
    private static HudAccessor hud() { return (HudAccessor) mc().gui.hud; }
    private static String text(Component c) { return c == null ? "" : c.getString(); }

    private static Scoreboard board() {
        if (mc().level == null) throw new IllegalStateException("The player is not in a world");
        return mc().level.getScoreboard();
    }

    static void register(Map<String, LuaApi.Native> n) {
        // ------------------------------------------------------------ HUD parts
        n.put("hudState", (sc, l) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            HudAccessor h = hud();
            m.put("actionbar", text(h.luancher$overlayMessage()));
            m.put("actionbarTime", (double) h.luancher$overlayMessageTime());
            m.put("title", text(h.luancher$title()));
            m.put("subtitle", text(h.luancher$subtitle()));
            m.put("titleTime", (double) h.luancher$titleTime());
            m.put("fadeIn", (double) h.luancher$titleFadeIn());
            m.put("stay", (double) h.luancher$titleStay());
            m.put("fadeOut", (double) h.luancher$titleFadeOut());
            return of(m);
        });
        n.put("hudVisible", (sc, l) -> {
            boolean hide = !l.toBoolean(2);
            switch (str(l, 1)) {
                case "sidebar" -> hideSidebar = sidebarHidden.put(sc, hide);
                case "bossbars" -> hideBossBars = barsHidden.put(sc, hide);
                case "actionbar" -> hideActionBar = actionHidden.put(sc, hide);
                case "title" -> hideTitle = titleHidden.put(sc, hide);
                default -> throw new IllegalArgumentException("Unknown HUD part " + str(l, 1));
            }
            return NONE;
        });
        n.put("hudIsVisible", (sc, l) -> of(switch (str(l, 1)) {
            case "sidebar" -> !hideSidebar;
            case "bossbars" -> !hideBossBars;
            case "actionbar" -> !hideActionBar;
            default -> !hideTitle;
        }));
        // titleShow(title, subtitle, fadeIn, stay, fadeOut) in ticks, client side only
        n.put("titleShow", (sc, l) -> {
            beforeTitle();
            var h = mc().gui.hud;
            h.setTimes((int) l.toNumber(3), (int) l.toNumber(4), (int) l.toNumber(5));
            h.setSubtitle(Component.literal(str(l, 2)));
            h.setTitle(Component.literal(str(l, 1)));
            titles.put(sc, Title.read());
            return NONE;
        });
        n.put("titleClear", (sc, l) -> {
            beforeTitle();
            mc().gui.hud.clearTitles();
            titles.put(sc, Title.read());
            return NONE;
        });

        // ------------------------------------------------------------ boss bars
        n.put("bossBars", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (LerpingBossEvent e : bars().values()) out.add(bar(e));
            return of(out);
        });
        // bossBarAdd(name, progress, color, overlay) -> id
        n.put("bossBarAdd", (sc, l) -> {
            UUID id = UUID.randomUUID();
            float amount = (float) clamp01(l.toNumber(2));
            LerpingBossEvent e = new LerpingBossEvent(id, Component.literal(str(l, 1)), amount,
                color(str(l, 3)), overlay(str(l, 4)), false, false, false);
            bars().put(id, e);
            LOCAL_BARS.put(id, new LocalBar(sc, e, amount));
            return of(id.toString());
        });
        // bossBarSet(id, key, value): Name, Progress, Color, Overlay (only bars made by scripts)
        n.put("bossBarSet", (sc, l) -> {
            var bar = localBar(str(l, 1));
            var e = bar.event;
            switch (str(l, 2)) {
                case "Name" -> e.setName(bar.names.put(sc, Component.literal(str(l, 3))));
                case "Progress" -> e.setProgress(bar.progress.put(sc, (float) clamp01(l.toNumber(3))));
                case "Color" -> e.setColor(bar.colors.put(sc, color(str(l, 3))));
                case "Overlay" -> e.setOverlay(bar.overlays.put(sc, overlay(str(l, 3))));
                default -> throw new IllegalArgumentException("A boss bar has Name, Progress, Color and Overlay");
            }
            return NONE;
        });
        n.put("bossBarRemove", (sc, l) -> {
            UUID id = UUID.fromString(str(l, 1));
            var bar = LOCAL_BARS.get(id);
            if (bar != null && bars().remove(id, bar.event)) {
                if (bar.creator == sc) LOCAL_BARS.remove(id);
                else bar.removedBy = sc;
            }
            return NONE;
        });

        // ------------------------------------------------------------ scoreboard
        n.put("sbObjectives", (sc, l) -> {
            Scoreboard b = board();
            List<Object> out = new ArrayList<>();
            for (Objective o : b.getObjectives()) out.add(objective(b, o));
            return of(out);
        });
        n.put("sbObjective", (sc, l) -> {
            Scoreboard b = board();
            Objective o = l.isNumber(1) ? null : b.getObjective(str(l, 1));
            return o == null ? NIL : of(objective(b, o));
        });
        // sbDisplayed(slot) -> objective name or nil (slot: sidebar, list, below_name)
        n.put("sbDisplayed", (sc, l) -> {
            Objective o = board().getDisplayObjective(slot(str(l, 1)));
            return o == null ? NIL : of(o.getName());
        });
        // sbScores(objective) -> {Owner, Text, Value, Hidden}, highest first
        n.put("sbScores", (sc, l) -> {
            Scoreboard b = board();
            Objective o = b.getObjective(str(l, 1));
            if (o == null) return NIL;
            return of(scores(b, o, false));
        });
        n.put("sbScore", (sc, l) -> {
            Scoreboard b = board();
            Objective o = b.getObjective(str(l, 2));
            if (o == null) return NIL;
            var info = b.getPlayerScoreInfo(ScoreHolder.forNameOnly(str(l, 1)), o);
            return info == null ? NIL : of((double) info.value());
        });
        n.put("sbTeams", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (PlayerTeam t : board().getPlayerTeams()) out.add(team(t));
            return of(out);
        });
        n.put("sbPlayerTeam", (sc, l) -> {
            PlayerTeam t = board().getPlayersTeam(str(l, 1));
            return t == null ? NIL : of(team(t));
        });
        // sidebar() -> {Title, Objective, Lines = {{Text, Score, ScoreText, Owner}}} as the HUD shows it (max 15 lines)
        n.put("sidebar", (sc, l) -> {
            if (mc().level == null) return NIL;
            Scoreboard b = board();
            Objective o = sidebarObjective(b);
            if (o == null) return NIL;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("Title", text(o.getDisplayName()));
            m.put("Objective", o.getName());
            m.put("Local", o == localSidebar);
            m.put("Lines", scores(b, o, true));
            return of(m);
        });
        // sidebarSet(title, linesText): a script's own sidebar (client side), lines separated by \n, top first
        n.put("sidebarSet", (sc, l) -> {
            changeSidebar(sc, Sidebar.parse(str(l, 1), str(l, 2)));
            return NONE;
        });
        n.put("sidebarClear", (sc, l) -> {
            if (localSidebar != null && mc().level != null) changeSidebar(sc, null);
            return NONE;
        });
    }

    private static Map<UUID, LerpingBossEvent> bars() {
        return ((BossOverlayAccessor) mc().gui.hud.getBossOverlay()).luancher$events();
    }

    private static LocalBar localBar(String id) {
        UUID u = UUID.fromString(id);
        LocalBar e = LOCAL_BARS.get(u);
        if (e == null || bars().get(u) != e.event) throw new IllegalStateException("This boss bar is gone (only bars made by scripts can be changed)");
        return e;
    }

    private static Map<String, Object> bar(BossEvent e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", e.getId().toString());
        m.put("Name", text(e.getName()));
        m.put("Progress", (double) ((dev.luancher.mod.mixin.LerpingBossAccessor) e).luancher$target());
        m.put("Color", e.getColor().name().toLowerCase(Locale.ROOT));
        m.put("Overlay", e.getOverlay().name().toLowerCase(Locale.ROOT));
        m.put("DarkenScreen", e.shouldDarkenScreen());
        m.put("PlayMusic", e.shouldPlayBossMusic());
        m.put("CreateFog", e.shouldCreateWorldFog());
        var local = LOCAL_BARS.get(e.getId());
        m.put("Local", local != null && local.event == e);
        return m;
    }

    private static BossEvent.BossBarColor color(String s) {
        try { return BossEvent.BossBarColor.valueOf(s.toUpperCase(Locale.ROOT)); }
        catch (RuntimeException e) { return BossEvent.BossBarColor.PURPLE; }
    }

    private static BossEvent.BossBarOverlay overlay(String s) {
        try { return BossEvent.BossBarOverlay.valueOf(s.toUpperCase(Locale.ROOT)); }
        catch (RuntimeException e) { return BossEvent.BossBarOverlay.PROGRESS; }
    }

    private static DisplaySlot slot(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "list", "tab" -> DisplaySlot.LIST;
            case "below_name", "belowname" -> DisplaySlot.BELOW_NAME;
            default -> DisplaySlot.SIDEBAR;
        };
    }

    /** The objective the sidebar shows: the team-colored slot of your team first, like the game does. */
    private static Objective sidebarObjective(Scoreboard b) {
        var p = mc().player;
        if (p != null) {
            PlayerTeam t = b.getPlayersTeam(p.getScoreboardName());
            if (t != null) {
                var c = t.getColor();
                if (c.isPresent()) {
                    DisplaySlot s = null;
                    try { s = DisplaySlot.valueOf("TEAM_" + c.get().name()); } catch (IllegalArgumentException ignored) { }
                    if (s != null && b.getDisplayObjective(s) != null) return b.getDisplayObjective(s);
                }
            }
        }
        return b.getDisplayObjective(DisplaySlot.SIDEBAR);
    }

    private static Map<String, Object> objective(Scoreboard b, Objective o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Name", o.getName());
        m.put("DisplayName", text(o.getDisplayName()));
        m.put("Criteria", o.getCriteria().getName());
        m.put("RenderType", o.getRenderType().getId());
        List<Object> slots = new ArrayList<>();
        for (DisplaySlot s : DisplaySlot.values()) if (b.getDisplayObjective(s) == o) slots.add(s.getSerializedName());
        m.put("Slots", slots);
        return m;
    }

    private static List<Object> scores(Scoreboard b, Objective o, boolean asShown) {
        List<PlayerScoreEntry> list = new ArrayList<>(b.listPlayerScores(o));
        if (asShown) list.removeIf(PlayerScoreEntry::isHidden);
        list.sort(Comparator.comparingInt(PlayerScoreEntry::value).reversed().thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER));
        if (asShown && list.size() > 15) list = list.subList(0, 15);
        var fmt = o.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
        List<Object> out = new ArrayList<>();
        for (PlayerScoreEntry e : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            PlayerTeam t = b.getPlayersTeam(e.owner());
            m.put("Text", text(PlayerTeam.formatNameForTeam(t, e.ownerName())));
            m.put("Owner", e.owner());
            m.put("Score", (double) e.value());
            m.put("ScoreText", text(e.formatValue(e.numberFormatOverride() != null ? e.numberFormatOverride() : fmt)));
            m.put("Hidden", e.isHidden());
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> team(PlayerTeam t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Name", t.getName());
        m.put("DisplayName", text(t.getDisplayName()));
        m.put("Prefix", text(t.getPlayerPrefix()));
        m.put("Suffix", text(t.getPlayerSuffix()));
        m.put("Color", t.getColor().map(c -> c.getSerializedName()).orElse(""));
        m.put("Players", new ArrayList<Object>(t.getPlayers()));
        return m;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    static void levelChanged(net.minecraft.client.multiplayer.ClientLevel level) {
        Objective stored = localSidebar != null ? localSidebar : sidebarBefore;
        Scoreboard previous = stored == null ? sidebarBoard : stored.getScoreboard();
        if (level == null || (previous != null && level.getScoreboard() != previous)) {
            localSidebar = sidebarBefore = null;
            sidebarBoard = null;
            sidebars.clear();
        }
        if (level == null) {
            // The HUD can outlive a connection. Remove only local objects, never replay the previous server.
            if (!titles.empty() && titles.get(null).current()) mc().gui.hud.clearTitles();
            titles.clear();
            titleBefore = null;
            LOCAL_BARS.forEach((id, local) -> bars().remove(id, local.event));
            LOCAL_BARS.clear();
        }
    }

    private static boolean currentSidebar(Scoreboard b) {
        Objective expected = localSidebar == null ? sidebarBefore : localSidebar;
        return b.getDisplayObjective(DisplaySlot.SIDEBAR) == expected
            && (expected == null || b.getObjective(expected.getName()) == expected);
    }

    private static void removeSidebar(Scoreboard b) {
        if (localSidebar != null && b.getObjective(localSidebar.getName()) == localSidebar)
            b.removeObjective(localSidebar);
        localSidebar = null;
    }

    private static void changeSidebar(LuaScript sc, Sidebar value) {
        var b = board();
        if (sidebars.empty() || !currentSidebar(b)) {
            sidebars.clear();
            sidebarBefore = b.getDisplayObjective(DisplaySlot.SIDEBAR);
            removeSidebar(b);
            if (value == null) { sidebarBefore = null; sidebarBoard = null; return; }
        }
        sidebarBoard = b;
        sidebars.put(sc, value);
        drawSidebar(b, value);
    }

    private static void drawSidebar(Scoreboard b, Sidebar value) {
        removeSidebar(b);
        if (value == null) {
            if (sidebarBefore != null && b.getObjective(sidebarBefore.getName()) == sidebarBefore)
                b.setDisplayObjective(DisplaySlot.SIDEBAR, sidebarBefore);
            return;
        }
        String key = LOCAL_SIDEBAR;
        for (int i = 1; b.getObjective(key) != null; i++) key = LOCAL_SIDEBAR + "_" + i;
        Objective o = b.addObjective(key, ObjectiveCriteria.DUMMY, Component.literal(value.title),
            ObjectiveCriteria.RenderType.INTEGER, false, BlankFormat.INSTANCE);
        localSidebar = o;
        String[] lines = value.lines;
        for (int i = 0; i < lines.length; i++) {
            var acc = b.getOrCreatePlayerScore(ScoreHolder.forNameOnly("§" + Integer.toHexString(i % 16) + "§r#" + i), o, true);
            acc.set(value.topScore - i);
            acc.display(Component.literal(lines[i]));
        }
        b.setDisplayObjective(DisplaySlot.SIDEBAR, o);
    }

    static void end(LuaScript sc, boolean success) {
        if (sidebarHidden.end(sc, success)) hideSidebar = sidebarHidden.get(false);
        if (barsHidden.end(sc, success)) hideBossBars = barsHidden.get(false);
        if (actionHidden.end(sc, success)) hideActionBar = actionHidden.get(false);
        if (titleHidden.end(sc, success)) hideTitle = titleHidden.get(false);
        if (!titles.empty()) {
            Title visible = titles.get(null);
            if (titles.end(sc, success)) {
                if (visible.current()) titles.get(titleBefore).restore();
                else titles.clear();
            }
            if (titles.empty()) titleBefore = null;
        }
        if (!LOCAL_BARS.isEmpty()) LOCAL_BARS.values().removeIf(bar -> bar.end(sc, success));
        if (sidebars.end(sc, success) && mc().level != null) {
            Scoreboard b = board();
            if (currentSidebar(b)) drawSidebar(b, sidebars.get(null));
            else { removeSidebar(b); sidebars.clear(); }
        }
        if (!sidebars.hasPending() && sidebars.get(null) == null) {
            sidebars.clear();
            sidebarBefore = null;
            sidebarBoard = null;
        }
    }

    static void resetGame() { end(null, false); }
}
