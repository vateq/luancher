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
        if (pipe == null) throw new IllegalStateException("DiscordPresence: call Start(applicationId) first");
        try { write0(op, json); }
        catch (java.io.IOException e) {
            disconnected(pipe);
            throw new IllegalStateException("DiscordPresence: Discord closed the connection");
        }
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
                        if (!receive(p, op, JsonParser.parseString(s).getAsJsonObject())) break;
                    } catch (RuntimeException ignored) { }
                }
            } catch (java.io.IOException ignored) {
                // A local close also wakes a blocked reader.
            } finally { disconnected(p); }
        }, "Luancher Discord RPC");
        t.setDaemon(true);
        t.start();
    }

    /** A previous reader can wake after Clear or after a new session has already been opened. */
    static synchronized boolean receive(RandomAccessFile source, int op, JsonObject o) {
        if (source != pipe || pipe == null) return false;
        if (op == 2) {
            String reason = o.has("message") ? o.get("message").getAsString() : o.toString();
            close();
            status = "closed: " + reason;
            return false;
        }
        String evt = o.has("evt") && !o.get("evt").isJsonNull() ? o.get("evt").getAsString() : "";
        if (evt.equals("READY")) {
            var u = o.getAsJsonObject("data").getAsJsonObject("user");
            user = u.has("global_name") && !u.get("global_name").isJsonNull() ? u.get("global_name").getAsString() : u.get("username").getAsString();
            status = "connected";
        } else if (evt.equals("ERROR")) {
            status = "error: " + o.getAsJsonObject("data").get("message").getAsString();
        }
        return true;
    }

    static synchronized void disconnected(RandomAccessFile source) {
        if (pipe == null || source != pipe) return;
        close();
        status = "disconnected";
    }

    static synchronized void close() {
        try { if (pipe != null) pipe.close(); } catch (Exception ignored) {}
        pipe = null;
        owner = null;
        user = "";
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

    static synchronized void releaseOwnedBy(LuaScript s) {
        if (s == null || s == owner) close();
    }

    static synchronized boolean owns(LuaScript s) { return s == owner && pipe != null; }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("discordStart", (sc, l) -> {
            synchronized (DiscordRpc.class) {
                connect(str(l, 1));
                owner = sc;
            }
            return NONE;
        });
        // discordSet(activityJson | nil): the activity object Discord shows (nil clears it)
        n.put("discordSet", (sc, l) -> {
            String act = l.isNoneOrNil(1) ? "null" : str(l, 1);
            write(1, "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":" + PID + ",\"activity\":" + act + "},\"nonce\":\"" + (++nonce) + "\"}");
            return NONE;
        });
        n.put("discordStop", (sc, l) -> { close(); return NONE; });
        n.put("discordStatus", (sc, l) -> {
            synchronized (DiscordRpc.class) { return of(status, user); }
        });
    }
}
