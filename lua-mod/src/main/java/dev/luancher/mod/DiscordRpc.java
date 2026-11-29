package dev.luancher.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * DiscordPresenceService: Discord Rich Presence through the Discord app's local pipe (no library, no network).
 * Needs the Discord desktop app running and a Discord application id (its images are the application's art
 * assets, or https:// picture URLs).
 */
final class DiscordRpc {
    private DiscordRpc() {}

    private static RandomAccessFile pipe;
    private static String clientId;
    private static volatile String status = "not started";
    private static volatile String user = "";
    private static LuaScript owner;
    private static int nonce;
    private static final long PID = ProcessHandle.current().pid();

    private static synchronized void write(int op, String json) {
        try { write0(op, json); }
        catch (java.io.IOException e) { status = "disconnected"; throw new IllegalStateException("DiscordPresence: Discord closed the connection"); }
    }

    private static void write0(int op, String json) throws java.io.IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(8 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(op).putInt(data.length).put(data);
        pipe.write(b.array());
    }

    private static void reader(RandomAccessFile p) {
        Thread t = new Thread(() -> {
            try {
                byte[] head = new byte[8];
                while (true) {
                    p.readFully(head);
                    ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
                    int op = h.getInt(), len = h.getInt();
                    if (len < 0 || len > (1 << 20)) break;
                    byte[] body = new byte[len];
                    p.readFully(body);
                    String s = new String(body, StandardCharsets.UTF_8);
                    try {
                        JsonObject o = JsonParser.parseString(s).getAsJsonObject();
                        if (op == 2) { status = "closed: " + (o.has("message") ? o.get("message").getAsString() : s); break; }
                        String evt = o.has("evt") && !o.get("evt").isJsonNull() ? o.get("evt").getAsString() : "";
                        if (evt.equals("READY")) {
                            status = "connected";
                            var u = o.getAsJsonObject("data").getAsJsonObject("user");
                            user = u.has("global_name") && !u.get("global_name").isJsonNull() ? u.get("global_name").getAsString() : u.get("username").getAsString();
                        } else if (evt.equals("ERROR")) {
                            status = "error: " + o.getAsJsonObject("data").get("message").getAsString();
                        }
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable e) {
                if (status.equals("connected") || status.startsWith("connecting")) status = "disconnected";
            }
        }, "Luancher Discord RPC");
        t.setDaemon(true);
        t.start();
    }

    static synchronized void close() {
        try { if (pipe != null) pipe.close(); } catch (Exception ignored) {}
        pipe = null;
        owner = null;
        status = "not started";
    }

    private static synchronized void connect(String id) {
        if (pipe != null && id.equals(clientId) && status.equals("connected")) return;
        close();
        Exception last = null;
        for (int i = 0; i < 10; i++) {
            try {
                pipe = new RandomAccessFile("\\\\.\\pipe\\discord-ipc-" + i, "rw");
                break;
            } catch (Exception e) { last = e; }
        }
        if (pipe == null) {
            status = "Discord is not running";
            throw new IllegalStateException("DiscordPresence: the Discord app is not running (" + (last == null ? "" : last.getMessage()) + ")");
        }
        clientId = id;
        status = "connecting";
        write(0, "{\"v\":1,\"client_id\":\"" + id.replace("\"", "") + "\"}");
        reader(pipe);
    }

    static void releaseOwnedBy(LuaScript s) {
        if (s == null || s == owner) close();
    }

    static boolean owns(LuaScript s) { return s == owner && pipe != null; }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("discordStart", (sc, l) -> {
            connect(str(l, 1));
            owner = sc;
            return NONE;
        });
        // discordSet(activityJson | nil): the activity object Discord shows (nil clears it)
        n.put("discordSet", (sc, l) -> {
            if (pipe == null) throw new IllegalStateException("DiscordPresence: call Start(applicationId) first");
            String act = l.isNoneOrNil(1) ? "null" : str(l, 1);
            write(1, "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":" + PID + ",\"activity\":" + act + "},\"nonce\":\"" + (++nonce) + "\"}");
            return NONE;
        });
        n.put("discordStop", (sc, l) -> { close(); return NONE; });
        n.put("discordStatus", (sc, l) -> of(status, user));
    }
}
