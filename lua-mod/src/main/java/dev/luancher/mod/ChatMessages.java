package dev.luancher.mod;

import dev.luancher.mod.mixin.ChatComponentAccessor;
import dev.luancher.mod.mixin.ConfirmScreenAccessor;
import dev.luancher.mod.mixin.PackConfirmScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.of;

/**
 * ChatService.GetMessages (the chat's messages with their clickable parts, "Interactions") and
 * GameService.AcceptResourcePack / OnResourcePackAcceptSuccess (server resource packs).
 */
final class ChatMessages {
    private ChatMessages() {}

    // ------------------------------------------------------------------ chat messages and their click actions
    /** Click actions handed to scripts, by id. Old ones are dropped. */
    private static final Map<Long, ClickEvent> CLICKS = new LinkedHashMap<>(256, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, ClickEvent> e) { return size() > 8192; }
    };
    private static long nextClick = 1;

    /** A chat message as a Lua table: Text, Source, Age, Interactions = {{Text, Action, Value, Hover, Id}, ...}. */
    static synchronized Map<String, Object> describe(Component content, String source, double age) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Text", content.getString());
        m.put("Source", source);
        m.put("Age", age);
        List<Object> inter = new ArrayList<>();
        // parts of the text next to each other with the same click action are one interaction
        ClickEvent[] cur = {null};
        HoverEvent[] curHover = {null};
        StringBuilder text = new StringBuilder();
        Runnable flush = () -> {
            if (cur[0] != null) inter.add(interaction(cur[0], curHover[0], text.toString()));
            cur[0] = null;
            curHover[0] = null;
            text.setLength(0);
        };
        content.visit((Style style, String part) -> {
            ClickEvent ce = style.getClickEvent();
            if (ce != cur[0]) { flush.run(); cur[0] = ce; curHover[0] = style.getHoverEvent(); }
            if (ce != null) text.append(part);
            return Optional.empty();
        }, Style.EMPTY);
        flush.run();
        m.put("Interactions", inter);
        return m;
    }

    private static Map<String, Object> interaction(ClickEvent ce, HoverEvent hover, String text) {
        long id = nextClick++;
        CLICKS.put(id, ce);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Text", text);
        m.put("Action", ce.action().name().toLowerCase(java.util.Locale.ROOT));
        m.put("Value", valueOf(ce));
        m.put("Hover", hover instanceof HoverEvent.ShowText st ? st.value().getString() : "");
        m.put("Id", (double) id);
        return m;
    }

    private static String valueOf(ClickEvent ce) {
        if (ce instanceof ClickEvent.RunCommand r) return r.command();
        if (ce instanceof ClickEvent.SuggestCommand s) return s.command();
        if (ce instanceof ClickEvent.OpenUrl u) return u.uri().toString();
        if (ce instanceof ClickEvent.CopyToClipboard c) return c.value();
        if (ce instanceof ClickEvent.ChangePage p) return String.valueOf(p.page());
        if (ce instanceof ClickEvent.Custom c) return c.id().toString();
        if (ce instanceof ClickEvent.OpenFile f) return f.path();
        return "";
    }

    private static String sourceName(GuiMessage g) {
        if (g.source() == null) return "system";
        return switch (g.source().name()) {
            case "PLAYER" -> "player";
            case "SYSTEM_CLIENT" -> "client";
            default -> "system";
        };
    }

    /** Does what clicking that part of the message does. True when something was done. */
    private static boolean click(LuaScript sc, ClickEvent ce) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (ce instanceof ClickEvent.RunCommand r) {
            if (p == null) throw new IllegalStateException("Click: join a world or server first");
            if (!ScriptManager.allowChat(sc)) throw new IllegalStateException("Too often: chat commands can be sent once per second");
            String cmd = r.command().trim();
            if (cmd.startsWith("/")) p.connection.sendCommand(cmd.substring(1));
            else if (!cmd.isEmpty()) p.connection.sendChat(cmd);
            return true;
        }
        if (ce instanceof ClickEvent.SuggestCommand s) {
            mc.gui.openChatAndAddText(ChatComponent.ChatMethod.MESSAGE, s.command());
            return true;
        }
        if (ce instanceof ClickEvent.OpenUrl u) {
            // the game's own "Open this link?" question
            net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(mc.gui.screen(), u.uri());
            return true;
        }
        if (ce instanceof ClickEvent.CopyToClipboard c) {
            mc.keyboardHandler.setClipboard(c.value());
            return true;
        }
        if (ce instanceof ClickEvent.Custom c) {
            if (p == null) throw new IllegalStateException("Click: join a server first");
            p.connection.send(new ServerboundCustomClickActionPacket(c.id(), c.payload()));
            return true;
        }
        return false;   // book pages, files and dialogs do nothing from chat
    }

    // ------------------------------------------------------------------ server resource packs
    record Pack(UUID id, String url, String hash, boolean required) {}

    /** Packs the server asked for that got no final answer yet. */
    private static final Map<UUID, Pack> PENDING = new ConcurrentHashMap<>();
    private static final Map<UUID, Pack> KNOWN = new ConcurrentHashMap<>();

    /** Netty thread: the server asks the client to use a resource pack. */
    static void onIncoming(Packet<?> packet) {
        if (packet instanceof ClientboundResourcePackPushPacket push) {
            Pack pk = new Pack(push.id(), push.url(), push.hash(), push.required());
            PENDING.put(pk.id, pk);
            KNOWN.put(pk.id, pk);
            Minecraft.getInstance().execute(() -> ScriptManager.broadcast("rprequest", pk.url, pk.required, pk.id.toString()));
        }
    }

    /** Any thread: the client answers the server about a pack. */
    static void onOutgoing(Packet<?> packet) {
        if (!(packet instanceof ServerboundResourcePackPacket rp)) return;
        if (rp.action().isTerminal()) PENDING.remove(rp.id());
        if (rp.action() == ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED) {
            Pack pk = KNOWN.get(rp.id());
            String url = pk == null ? "" : pk.url;
            Minecraft.getInstance().execute(() -> ScriptManager.broadcast("rpsuccess", url, rp.id().toString()));
        }
    }

    static void onLeave() {
        PENDING.clear();
        KNOWN.clear();
    }

    /**
     * Accepts the server's resource pack. download = true: like clicking "Yes" (the game downloads and loads it).
     * download = false: tells the server it was accepted and loaded, without downloading it.
     */
    private static boolean accept(boolean download) {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.gui.screen();
        boolean prompt = s instanceof PackConfirmScreenAccessor;
        if (download) {
            if (prompt) { ((ConfirmScreenAccessor) s).luancher$callback().accept(true); return true; }
            return false;   // no question open: the game already downloads packs that need no answer
        }
        var conn = mc.getConnection();
        if (conn == null || PENDING.isEmpty()) {
            if (prompt) mc.gui.setScreen(((PackConfirmScreenAccessor) s).luancher$parent());
            return false;
        }
        for (Pack pk : new ArrayList<>(PENDING.values())) {
            conn.send(new ServerboundResourcePackPacket(pk.id, ServerboundResourcePackPacket.Action.ACCEPTED));
            conn.send(new ServerboundResourcePackPacket(pk.id, ServerboundResourcePackPacket.Action.DOWNLOADED));
            conn.send(new ServerboundResourcePackPacket(pk.id, ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED));
        }
        if (prompt) mc.gui.setScreen(((PackConfirmScreenAccessor) s).luancher$parent());
        return true;
    }

    // ------------------------------------------------------------------ natives
    static void register(Map<String, LuaApi.Native> n) {
        n.put("chatMessages", (sc, l) -> {
            int count = l.isNoneOrNil(1) ? 100 : (int) Math.max(0, Math.min(1000, l.toNumber(1)));
            Minecraft mc = Minecraft.getInstance();
            List<GuiMessage> all = ((ChatComponentAccessor) mc.gui.hud.getChat()).luancher$allMessages();
            List<Object> out = new ArrayList<>();
            // the chat keeps the newest first; the list is oldest first, so messages[#messages] is the newest
            for (int i = Math.min(count, all.size()) - 1; i >= 0; i--) {
                GuiMessage g = all.get(i);
                out.add(describe(g.content(), sourceName(g), Math.max(0, mc.gui.hud.getGuiTicks() - g.addedTime()) / 20.0));
            }
            return of(out);
        });
        n.put("chatClick", (sc, l) -> {
            long id = (long) l.toNumber(1);
            ClickEvent ce;
            synchronized (ChatMessages.class) { ce = CLICKS.get(id); }
            if (ce == null) throw new IllegalStateException("Click: this message is too old, get the messages again");
            return of(click(sc, ce));
        });
        n.put("rpAccept", (sc, l) -> of(accept(l.isNoneOrNil(1) || l.toBoolean(1))));
        n.put("rpRequests", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (Pack pk : PENDING.values()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("Url", pk.url);
                m.put("Hash", pk.hash);
                m.put("Required", pk.required);
                m.put("Id", pk.id.toString());
                out.add(m);
            }
            return of(out);
        });
    }

}
