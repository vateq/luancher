package dev.luancher.mod;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.*;

/** On-demand reads. A HUD extraction only updates counters while a script is listening. */
public final class ClientViewApi {
    private ClientViewApi() {}

    private static final Map<LuaScript, Frames> HUD = new HashMap<>();
    private static final java.util.Set<LuaScript> RELOADS = new java.util.LinkedHashSet<>();
    private static final java.util.Set<LuaScript> FRAMES = new java.util.LinkedHashSet<>();
    private static LuaScript[] frameListeners = new LuaScript[0];
    private static boolean dispatching;
    private static long generation;

    /** This is the actual client frame, including menu frames, independent of HUD visibility and game ticks. */
    public static void rendered(long nanos) {
        LuaScript[] listeners = frameListeners;
        if (listeners.length == 0 || dispatching) return;
        dispatching = true;
        try {
            double elapsed = Math.max(0, nanos) * 1e-9;
            for (LuaScript sc : listeners) sc.renderFrame(elapsed);
        } finally { dispatching = false; }
    }

    public static void resourcesReloaded() {
        generation++;
        for (LuaScript sc : RELOADS) sc.queue("resourcesreloaded", generation);
    }

    static void listenFrames(LuaScript sc, boolean enabled) {
        if (enabled ? FRAMES.add(sc) : FRAMES.remove(sc)) frameListeners = FRAMES.toArray(LuaScript[]::new);
    }

    static void release(LuaScript sc) {
        listen(sc, false);
        listenFrames(sc, false);
        RELOADS.remove(sc);
    }

    private static final class Frames {
        long count;
        float partialTick;
    }

    static void init() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("luancher", "frames"), (graphics, delta) -> {
            if (!HUD.isEmpty() && !ClientFeature.HUD_FRAMES.disabled()) {
                try { frame(delta.getGameTimeDeltaPartialTick(false)); }
                catch (Throwable failure) { ClientFeature.HUD_FRAMES.fail(failure); }
            }
        });
    }

    static void frame(float partialTick) {
        for (Frames f : HUD.values()) {
            f.count++;
            f.partialTick = partialTick;
        }
    }

    static void tick() {
        if (HUD.isEmpty()) return;
        HUD.forEach((script, f) -> {
            if (f.count != 0) {
                script.queue("hudframes", f.count, f.partialTick);
                f.count = 0;
            }
        });
    }

    static void listen(LuaScript owner, boolean enable) {
        if (enable) HUD.computeIfAbsent(owner, s -> new Frames());
        else HUD.remove(owner);
    }

    static void register(Map<String, LuaApi.Native> n) {
        // renderFrames(enabled) toggles renderframe(deltaSeconds), delivered immediately once per rendered frame.
        n.put("renderFrames", (sc, l) -> {
            if (!l.isBoolean(1)) throw new IllegalArgumentException("Expected a boolean");
            listenFrames(sc, l.toBoolean(1));
            return NONE;
        });
        // resourceReloads(enabled) toggles resourcesreloaded(generation) after successful resource loads.
        n.put("resourceReloads", (sc, l) -> {
            if (!l.isBoolean(1)) throw new IllegalArgumentException("Expected a boolean");
            if (l.toBoolean(1)) RELOADS.add(sc); else RELOADS.remove(sc);
            return NONE;
        });
        // hudFrames(enabled) toggles one event per tick with the number of HUD draws and the last partial tick.
        n.put("hudFrames", (sc, l) -> {
            if (!l.isBoolean(1)) throw new IllegalArgumentException("Expected a boolean");
            listen(sc, l.toBoolean(1));
            return NONE;
        });
        // displayInfo() returns framebuffer and UI sizes, scale, language, resource generation and pack IDs.
        n.put("displayInfo", (sc, l) -> {
            var window = mc().getWindow();
            double[] v = UiApi.viewport();
            return of(Map.of("Width", window.getWidth(), "Height", window.getHeight(),
                "UiWidth", v[0], "UiHeight", v[1], "GuiScale", window.getGuiScale(),
                "Language", mc().getLanguageManager().getSelected(),
                "Resources", System.identityHashCode(Language.getInstance()),
                "Packs", List.copyOf(mc().getResourcePackRepository().getSelectedIds())));
        });
        // weatherAt(x,y,z) returns biome and exposed precipitation, environment colors and clock data, or nil.
        n.put("weatherAt", (sc, l) -> weather(WorldData.position(l)));
        // cameraMatrices() returns camera position and column-major view rotation and combined projection matrices.
        n.put("cameraMatrices", (sc, l) -> {
            var camera = mc().gameRenderer.mainCamera();
            if (mc().level == null || !camera.isInitialized()) return NIL;
            var p = camera.position();
            return of(Map.of("X", p.x, "Y", p.y, "Z", p.z,
                "Rotation", matrix(camera.getViewRotationMatrix(new Matrix4f())),
                "ViewProjection", matrix(camera.getViewRotationProjectionMatrix(new Matrix4f()))));
        });
        // screenRay(uiX,uiY) returns world origin and unit direction as six numbers, or nil if no camera.
        n.put("screenRay", (sc, l) -> {
            if (!l.isNumber(1) || !l.isNumber(2)) throw new IllegalArgumentException("Expected UI coordinates");
            var camera = mc().gameRenderer.mainCamera();
            if (mc().level == null || !camera.isInitialized()) return NIL;
            var vp = UiApi.viewport();
            var d = unproject(camera.getViewRotationProjectionMatrix(new Matrix4f()),
                l.toNumber(1), l.toNumber(2), vp[0], vp[1]);
            var p = camera.position();
            return d == null ? NIL : of(p.x, p.y, p.z, d.x, d.y, d.z);
        });
        // textLayout(text,width?) returns the game's styled text metrics, wrapped line strings and their widths.
        n.put("textLayout", (sc, l) -> {
            String text = text(l, 4096);
            int width = l.isNoneOrNil(2) ? 1048576 : wrapWidth(l.toNumber(2));
            var font = mc().font;
            var lines = font.getSplitter().splitLines(text, width, Style.EMPTY);
            var plain = new ArrayList<String>();
            var widths = new ArrayList<Integer>();
            int max = 0;
            for (var line : lines) {
                int w = font.width(line);
                max = Math.max(max, w);
                plain.add(line.getString());
                widths.add(w);
            }
            if (text.isEmpty() || text.endsWith("\n")) {
                plain.add("");
                widths.add(0);
            }
            return of(Map.of("Width", max, "Height", font.lineHeight * plain.size(),
                "LineHeight", font.lineHeight, "Lines", plain, "Widths", widths));
        });
        // narrateUi(text) queues a system message with the game's narrator if enabled.
        n.put("narrateUi", (sc, l) -> {
            String text = text(l, 512);
            var narrator = mc().getNarrator();
            if (!narrator.isActive() || text.isBlank()) return of(false);
            narrator.saySystemQueued(net.minecraft.network.chat.Component.literal(text));
            return of(true);
        });
    }

    private static String text(Lua l, int limit) {
        String value = l.type(1) == Lua.LuaType.STRING ? str(l, 1) : null;
        if (value == null || value.length() > limit)
            throw new IllegalArgumentException("Expected text of at most " + limit + " characters");
        return value;
    }

    static int wrapWidth(double width) {
        if (!Double.isFinite(width) || width < 1 || width > 1048576)
            throw new IllegalArgumentException("Expected a text width between 1 and 1048576");
        return (int) width;
    }

    static List<Float> matrix(Matrix4f matrix) {
        var values = new ArrayList<Float>(16);
        for (float v : matrix.get(new float[16])) values.add(v);
        return values;
    }

    static Vector3f unproject(Matrix4f rotationProjection, double x, double y, double w, double h) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException("Expected finite UI coordinates");
        if (!(w > 0 && h > 0)) return null;
        var point = new Vector4f((float) (2 * x / w - 1), (float) (1 - 2 * y / h), 0.5f, 1);
        rotationProjection.invert(new Matrix4f()).transform(point);
        if (!point.isFinite() || point.w == 0) return null;
        var direction = new Vector3f(point.x, point.y, point.z).div(point.w).normalize();
        return direction.isFinite() ? direction : null;
    }

    private static Map<String, Float> color(Vector3fc c) {
        return Map.of("R", c.x(), "G", c.y(), "B", c.z());
    }

    private static Object[] weather(BlockPos pos) {
        var level = mc().level;
        if (!WorldData.available(level, pos)) return NIL;
        var biome = level.getBiome(pos).value();
        var attributes = level.environmentAttributes();
        var out = new LinkedHashMap<String, Object>();
        out.put("Rain", level.getRainLevel(1));
        out.put("Thunder", level.getThunderLevel(1));
        out.put("Precipitation", level.precipitationAt(pos).name());
        out.put("BiomePrecipitation", biome.getPrecipitationAt(pos, level.getSeaLevel()).name());
        out.put("BaseTemperature", biome.getBaseTemperature());
        out.put("Grass", biome.getGrassColor(pos.getX(), pos.getZ()) & 0xFFFFFF);
        out.put("Foliage", biome.getFoliageColor() & 0xFFFFFF);
        out.put("Water", biome.getWaterColor() & 0xFFFFFF);
        out.put("Sky", color(attributes.getValue(EnvironmentAttributes.SKY_COLOR, pos)));
        out.put("Fog", color(attributes.getValue(EnvironmentAttributes.FOG_COLOR, pos)));
        out.put("WaterFog", color(attributes.getValue(EnvironmentAttributes.WATER_FOG_COLOR, pos)));
        out.put("SunAngle", attributes.getValue(EnvironmentAttributes.SUN_ANGLE, pos));
        out.put("MoonAngle", attributes.getValue(EnvironmentAttributes.MOON_ANGLE, pos));
        out.put("Clock", level.getDefaultClockTime());
        out.put("OverworldClock", level.getOverworldClockTime());
        out.put("GameTime", level.getGameTime());
        return of(out);
    }
}
