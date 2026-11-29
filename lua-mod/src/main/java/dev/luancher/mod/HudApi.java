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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    private static String sidebarBefore;
    private static final Set<UUID> LOCAL_BARS = new HashSet<>();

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
                case "sidebar" -> hideSidebar = hide;
                case "bossbars" -> hideBossBars = hide;
                case "actionbar" -> hideActionBar = hide;
                case "title" -> hideTitle = hide;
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
            var h = mc().gui.hud;
            h.setTimes((int) l.toNumber(3), (int) l.toNumber(4), (int) l.toNumber(5));
            h.setSubtitle(Component.literal(str(l, 2)));
            h.setTitle(Component.literal(str(l, 1)));
            return NONE;
        });
        n.put("titleClear", (sc, l) -> { mc().gui.hud.clearTitles(); return NONE; });

        // ------------------------------------------------------------ boss bars
        n.put("bossBars", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (LerpingBossEvent e : bars().values()) out.add(bar(e));
            return of(out);
        });
        // bossBarAdd(name, progress, color, overlay) -> id
        n.put("bossBarAdd", (sc, l) -> {
            UUID id = UUID.randomUUID();
            LerpingBossEvent e = new LerpingBossEvent(id, Component.literal(str(l, 1)), (float) clamp01(l.toNumber(2)),
                color(str(l, 3)), overlay(str(l, 4)), false, false, false);
            bars().put(id, e);
            LOCAL_BARS.add(id);
            return of(id.toString());
        });
        // bossBarSet(id, key, value): Name, Progress, Color, Overlay (only bars made by scripts)
        n.put("bossBarSet", (sc, l) -> {
            LerpingBossEvent e = localBar(str(l, 1));
            switch (str(l, 2)) {
                case "Name" -> e.setName(Component.literal(str(l, 3)));
                case "Progress" -> e.setProgress((float) clamp01(l.toNumber(3)));
                case "Color" -> e.setColor(color(str(l, 3)));
                case "Overlay" -> e.setOverlay(overlay(str(l, 3)));
                default -> throw new IllegalArgumentException("A boss bar has Name, Progress, Color and Overlay");
            }
            return NONE;
        });
        n.put("bossBarRemove", (sc, l) -> {
            UUID id = UUID.fromString(str(l, 1));
            if (LOCAL_BARS.remove(id)) bars().remove(id);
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
            m.put("Local", o.getName().equals(LOCAL_SIDEBAR));
            m.put("Lines", scores(b, o, true));
            return of(m);
        });
        // sidebarSet(title, linesText): a script's own sidebar (client side), lines separated by \n, top first
        n.put("sidebarSet", (sc, l) -> {
            Scoreboard b = board();
            Objective cur = b.getDisplayObjective(DisplaySlot.SIDEBAR);
            if (cur != null && !cur.getName().equals(LOCAL_SIDEBAR)) sidebarBefore = cur.getName();
            Objective o = b.getObjective(LOCAL_SIDEBAR);
            if (o != null) b.removeObjective(o);
            o = b.addObjective(LOCAL_SIDEBAR, ObjectiveCriteria.DUMMY, Component.literal(str(l, 1)),
                ObjectiveCriteria.RenderType.INTEGER, false, BlankFormat.INSTANCE);
            String[] lines = str(l, 2).isEmpty() ? new String[0] : str(l, 2).split("\n", -1);
            for (int i = 0; i < lines.length && i < 15; i++) {
                var acc = b.getOrCreatePlayerScore(ScoreHolder.forNameOnly("§" + Integer.toHexString(i % 16) + "§r#" + i), o, true);
                acc.set(lines.length - i);
                acc.display(Component.literal(lines[i]));
            }
            b.setDisplayObjective(DisplaySlot.SIDEBAR, o);
            return NONE;
        });
        n.put("sidebarClear", (sc, l) -> { clearLocalSidebar(); return NONE; });
    }

    private static Map<UUID, LerpingBossEvent> bars() {
        return ((BossOverlayAccessor) mc().gui.hud.getBossOverlay()).luancher$events();
    }

    private static LerpingBossEvent localBar(String id) {
        UUID u = UUID.fromString(id);
        LerpingBossEvent e = bars().get(u);
        if (e == null || !LOCAL_BARS.contains(u)) throw new IllegalStateException("This boss bar is gone (only bars made by scripts can be changed)");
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
        m.put("Local", LOCAL_BARS.contains(e.getId()));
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

    private static void clearLocalSidebar() {
        if (mc().level == null) { sidebarBefore = null; return; }
        Scoreboard b = mc().level.getScoreboard();
        Objective o = b.getObjective(LOCAL_SIDEBAR);
        if (o != null) b.removeObjective(o);
        if (sidebarBefore != null && b.getDisplayObjective(DisplaySlot.SIDEBAR) == null) {
            Objective before = b.getObjective(sidebarBefore);
            if (before != null) b.setDisplayObjective(DisplaySlot.SIDEBAR, before);
        }
        sidebarBefore = null;
    }

    /** Reset: every HUD part visible again, the scripts' boss bars and sidebar removed. */
    static void resetGame() {
        hideSidebar = hideBossBars = hideActionBar = hideTitle = false;
        try {
            Map<UUID, LerpingBossEvent> m = bars();
            for (UUID id : LOCAL_BARS) m.remove(id);
        } catch (RuntimeException ignored) { }
        LOCAL_BARS.clear();
        try { clearLocalSidebar(); } catch (RuntimeException ignored) { }
    }
}
