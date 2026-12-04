package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * Services.Luancher (menu opening on/off, console logs in chat, /run), ChatService.IsChatting, GameService.Title and
 * GameService.Window (the game window, through SDL).
 */
public final class LuancherApi {
    private LuancherApi() {}

    /** MLua engine version: 1.0.x for every engine update, 1.x.0 for big ones. */
    public static final String MLUA_VERSION = "1.0.11";

    /** Scripts that turned menu opening off. Menus open again when they all turn it on or end. */
    private static final Set<LuaScript> MENU_OFF = ConcurrentHashMap.newKeySet();
    /** Every console line also goes to the chat. */
    static volatile boolean chatLogs;
    /** The console run started with /run in chat: its output goes to the chat too. */
    static volatile boolean chatRun;
    /** Window title set by GameService.Title.Set (null = Minecraft's own). */
    public static volatile String customTitle;

    public static boolean menusBlocked() {
        if (MENU_OFF.isEmpty()) return false;
        MENU_OFF.removeIf(s -> !s.isRunning());
        return !MENU_OFF.isEmpty();
    }

    static void releaseOwnedBy(LuaScript s) { if (s == null) MENU_OFF.clear(); else MENU_OFF.remove(s); }

    static boolean owns(LuaScript s) { return MENU_OFF.contains(s); }

    /** A console line: to the chat when asked, and to scripts listening with Luancher.OnConsoleLog. */
    static void onLog(LuaLog.Level level, String source, String text) {
        if (level == LuaLog.Level.INPUT) return;
        boolean toChat = chatLogs || (chatRun && "console".equals(source));
        if (toChat) {
            Minecraft mc = Minecraft.getInstance();
            int color = switch (level) { case WARN -> 0xFFD34D; case ERROR -> 0xFF5D6C; default -> 0xD0D0D0; };
            String line = "[" + source + "] " + text;
            mc.execute(() -> {
                if (mc.player != null) mc.gui.hud.getChat().addClientSystemMessage(Component.literal(line).withColor(color));   // not a chat event: no loops
            });
        }
    }

    /** /run code (or /lua code): runs it like the F9 console; its output shows in the chat. */
    static void runFromChat(String code) {
        code = code.trim();
        if (code.length() >= 2 && (code.startsWith("\"") && code.endsWith("\"") || code.startsWith("'") && code.endsWith("'")))
            code = code.substring(1, code.length() - 1);
        if (code.isEmpty()) { LuaLog.warn("Luancher", "Usage: /run print(\"hi\")"); return; }
        String c = code;
        Minecraft.getInstance().execute(() -> {
            chatRun = true;
            LuaLog.add(LuaLog.Level.INPUT, "chat", c.length() > 300 ? c.substring(0, 300) + "…" : c);
            ScriptManager.console().eval(c);
        });
    }

    private static java.util.List<Object> packetTypesCache;

    static synchronized java.util.List<Object> packetTypes() {
        if (packetTypesCache != null) return packetTypesCache;
        java.util.List<Object> out = new java.util.ArrayList<>();
        String[] phases = { "game", "common", "configuration", "ping", "cookie", "login", "status", "handshake" };
        String[] names = { "Game", "Common", "Configuration", "Ping", "Cookie", "Login", "Status", "Handshake" };
        for (int i = 0; i < phases.length; i++) {
            try {
                Class<?> c = Class.forName("net.minecraft.network.protocol." + phases[i] + "." + names[i] + "PacketTypes");
                for (var f : c.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType() != net.minecraft.network.protocol.PacketType.class) continue;
                    f.setAccessible(true);
                    var t = (net.minecraft.network.protocol.PacketType<?>) f.get(null);
                    String cls = "";
                    if (f.getGenericType() instanceof java.lang.reflect.ParameterizedType pt && pt.getActualTypeArguments()[0] instanceof Class<?> k)
                        cls = k.getName().substring(k.getName().lastIndexOf('.') + 1);
                    Map<String, Object> m = new java.util.HashMap<>();
                    m.put("id", t.id().getPath());
                    m.put("dir", t.flow() == net.minecraft.network.protocol.PacketFlow.SERVERBOUND ? "out" : "in");
                    m.put("class", cls);
                    m.put("phase", phases[i]);
                    out.add(m);
                }
            } catch (Throwable ignored) {}
        }
        packetTypesCache = out;
        return out;
    }

    private static long window() { return Minecraft.getInstance().getWindow().handle(); }

    static void register(Map<String, LuaApi.Native> n) {
        // menuOpening(on?): with an argument switches it for this script; returns whether menus can open.
        n.put("menuOpening", (sc, l) -> {
            if (!l.isNoneOrNil(1)) { if (l.toBoolean(1)) MENU_OFF.remove(sc); else MENU_OFF.add(sc); }
            return of(!menusBlocked());
        });
        n.put("chatLogs", (sc, l) -> {
            if (!l.isNoneOrNil(1)) chatLogs = l.toBoolean(1);
            return of(chatLogs);
        });
        n.put("mluaVersion", (sc, l) -> of(MLUA_VERSION));
        n.put("isChatting", (sc, l) -> of(Minecraft.getInstance().gui.screen() instanceof ChatScreen));
        n.put("chatText", (sc, l) -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof ChatScreen cs)) return of((Object) null);
            try {
                for (var f : ChatScreen.class.getDeclaredFields()) {
                    if (f.getType() == net.minecraft.client.gui.components.EditBox.class) {
                        f.setAccessible(true);
                        return of(((net.minecraft.client.gui.components.EditBox) f.get(cs)).getValue());
                    }
                }
            } catch (Throwable ignored) {}
            return of("");
        });

        // playerClick("Left"|"Right"|"Middle"): a real mouse click (attack / mine start, use / place, pick block)
        n.put("playerClick", (sc, l) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) throw new IllegalStateException("Not in a world");
            var acc = (dev.luancher.mod.mixin.MinecraftAccessor) mc;
            switch (str(l, 1)) {
                case "Left" -> { return of(acc.luancher$startAttack()); }
                case "Right" -> acc.luancher$startUseItem();
                case "Middle" -> acc.luancher$pickBlockOrEntity();
                default -> throw new IllegalArgumentException("Click: the button is Left, Right or Middle");
            }
            return of(true);
        });

        // packetTypes(): every packet the game knows: {id, dir ("in" = from the server, "out" = to it), class, phase}
        n.put("packetTypes", (sc, l) -> of(packetTypes()));

        // ------------------------------------------------------------ window title
        n.put("windowTitle", (sc, l) -> of(SDLVideo.SDL_GetWindowTitle(window())));
        n.put("setWindowTitle", (sc, l) -> {
            customTitle = l.isNoneOrNil(1) ? null : str(l, 1);
            Minecraft.getInstance().updateTitle();
            return NONE;
        });

        // ------------------------------------------------------------ window size / position (SDL)
        n.put("windowInfo", (sc, l) -> {
            var w = Minecraft.getInstance().getWindow();
            try (MemoryStack st = MemoryStack.stackPush()) {
                IntBuffer x = st.mallocInt(1), y = st.mallocInt(1), ww = st.mallocInt(1), hh = st.mallocInt(1);
                SDLVideo.SDL_GetWindowPosition(w.handle(), x, y);
                SDLVideo.SDL_GetWindowSize(w.handle(), ww, hh);
                Map<String, Object> m = new java.util.HashMap<>();
                m.put("x", (double) x.get(0)); m.put("y", (double) y.get(0));
                m.put("width", (double) ww.get(0)); m.put("height", (double) hh.get(0));
                m.put("pixelWidth", (double) w.getWidth()); m.put("pixelHeight", (double) w.getHeight());
                m.put("fullscreen", Minecraft.getInstance().options.fullscreen().get());
                m.put("focused", w.isFocused());
                return of(m);
            }
        });
        n.put("windowSet", (sc, l) -> {
            String what = str(l, 1);
            long h = window();
            boolean ok = switch (what) {
                case "position" -> SDLVideo.SDL_SetWindowPosition(h, (int) l.toNumber(2), (int) l.toNumber(3));
                case "size" -> SDLVideo.SDL_SetWindowSize(h, Math.max(320, (int) l.toNumber(2)), Math.max(240, (int) l.toNumber(3)));
                case "maximize" -> SDLVideo.SDL_MaximizeWindow(h);
                case "minimize" -> SDLVideo.SDL_MinimizeWindow(h);
                case "restore" -> SDLVideo.SDL_RestoreWindow(h);
                case "focus" -> SDLVideo.SDL_RaiseWindow(h);
                case "fullscreen" -> {
                    var mc = Minecraft.getInstance();
                    boolean on = l.toBoolean(2);
                    if (mc.options.fullscreen().get() != on) { mc.options.fullscreen().set(on); }
                    yield true;
                }
                default -> throw new IllegalArgumentException("Window: unknown action " + what);
            };
            return of(ok);
        });
    }
}
