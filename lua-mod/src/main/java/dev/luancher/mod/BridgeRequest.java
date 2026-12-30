package dev.luancher.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Pattern;

/** One authenticated loopback request. No socket, game or routing state is needed to parse it. */
record BridgeRequest(String method, String path, String query, String body) {
    private static final Pattern NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final int MAX_BODY = 4 * 1024 * 1024;

    static final class Rejected extends IOException {
        final int status;
        Rejected(int status, String message) { super(message); this.status = status; }
    }

    static BridgeRequest read(InputStream in, int port, String token) throws IOException {
        String start = line(in);
        if (start == null) return null;
        String[] parts = start.split(" ", -1);
        if (parts.length != 3 || !(parts[2].equals("HTTP/1.1") || parts[2].equals("HTTP/1.0"))
                || !parts[1].startsWith("/") || parts[1].startsWith("//") || parts[1].contains("#")
                || parts[1].contains("\t"))
            throw new Rejected(400, "Invalid request line");

        String host = null, supplied = null, length = null;
        int remaining = 32768;
        while (true) {
            String h = line(in);
            if (h == null) throw new Rejected(400, "Incomplete headers");
            if (h.isEmpty()) break;
            if ((remaining -= h.length() + 2) < 0) throw new Rejected(400, "Headers too large");
            int colon = h.indexOf(':');
            if (colon < 1 || !NAME.matcher(h).region(0, colon).matches())
                throw new Rejected(400, "Invalid header name");
            String value = h.substring(colon + 1).trim();
            switch (h.substring(0, colon).toLowerCase(Locale.ROOT)) {
                case "host" -> host = once(host, value);
                case "x-luancher-token" -> supplied = once(supplied, value);
                case "content-length" -> length = once(length, value);
                case "origin" -> throw new Rejected(403, "Browser requests are not supported");
                case "transfer-encoding" -> throw new Rejected(400, "Expected Content-Length");
            }
        }
        if (!("127.0.0.1:" + port).equals(host)) throw new Rejected(403, "Invalid Host");
        if (token == null || token.isEmpty() || supplied == null || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII)))
            throw new Rejected(401, "bad token");
        if (!parts[0].equals("GET") && !parts[0].equals("POST")) throw new Rejected(405, "Unsupported method");

        int size = 0;
        if (length != null) {
            if (length.isEmpty()) throw new Rejected(400, "Invalid Content-Length");
            for (int i = 0; i < length.length(); i++) {
                char c = length.charAt(i);
                if (c < '0' || c > '9') throw new Rejected(400, "Invalid Content-Length");
                size = size * 10 + c - '0';
                if (size > MAX_BODY) throw new Rejected(413, "Request too large");
            }
        }
        byte[] bytes = in.readNBytes(size);
        if (bytes.length != size) throw new Rejected(400, "Incomplete request body");
        int q = parts[1].indexOf('?');
        try {
            return new BridgeRequest(parts[0], q < 0 ? parts[1] : parts[1].substring(0, q),
                q < 0 ? "" : parts[1].substring(q + 1), StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException ex) {
            throw new Rejected(400, "Expected a UTF-8 body");
        }
    }

    // Stream the flat request schema. A small HTTP body can still describe millions of JSON nodes.
    JsonObject payload() {
        JsonObject data = new JsonObject();
        if (body.isBlank()) return data;
        var in = new JsonReader(new StringReader(body));
        in.setStrictness(Strictness.STRICT);
        try {
            expect(in, JsonToken.BEGIN_OBJECT, "a JSON object");
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (key.length() > 16 || key.contains("/")) throw new IllegalArgumentException("Invalid request field");
                if (data.has(key)) throw new IllegalArgumentException("Duplicate field: " + key);
                switch (path + "/" + key) {
                    case "/execute/name", "/run/name", "/debug/profile/name", "/debug/breakpoints/name" ->
                        data.addProperty(key, scriptName(string(in)));
                    case "/reset/name", "/clear/name", "/stop/name" -> {
                        String name = string(in);
                        data.addProperty(key, name.equals("console") ? name : scriptName(name));
                    }
                    case "/execute/profile", "/run/profile" -> {
                        expect(in, JsonToken.BOOLEAN, "a boolean");
                        data.addProperty(key, in.nextBoolean());
                    }
                    case "/debug/profile/execution" -> data.addProperty(key, positive(in, Integer.MAX_VALUE));
                    case "/debug/breakpoints/lines" -> data.add(key, breakpoints(in));
                    case "/debug/command/command", "/eval/code" -> data.addProperty(key, string(in));
                    default -> throw new IllegalArgumentException("Unexpected request field: " + shortKey(key));
                }
            }
            in.endObject();
            expect(in, JsonToken.END_DOCUMENT, "the end of the request");
            return data;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid JSON near " + shortKey(in.getPath()), e);
        }
    }

    private static JsonArray breakpoints(JsonReader in) throws IOException {
        expect(in, JsonToken.BEGIN_ARRAY, "an array of breakpoint lines");
        in.beginArray();
        JsonArray lines = new JsonArray();
        while (in.hasNext()) {
            if (lines.size() >= 1024) throw new IllegalArgumentException("At most 1024 breakpoints per script");
            if (in.peek() != JsonToken.BEGIN_OBJECT) {
                lines.add(positive(in, 999_999_999));
                continue;
            }
            in.beginObject();
            JsonObject point = new JsonObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (point.has(key)) throw new IllegalArgumentException("Duplicate field at " + in.getPath());
                switch (key) {
                    case "line" -> point.addProperty(key, positive(in, 999_999_999));
                    case "condition" -> {
                        String condition = string(in);
                        if (condition.length() > 256)
                            throw new IllegalArgumentException("Breakpoint condition exceeds 256 characters");
                        point.addProperty(key, condition);
                    }
                    default -> throw new IllegalArgumentException("Unknown breakpoint field: " + shortKey(key));
                }
            }
            if (!point.has("line")) throw new IllegalArgumentException("Missing line in breakpoint " + (lines.size() + 1));
            in.endObject();
            lines.add(point);
        }
        in.endArray();
        return lines;
    }

    private static String shortKey(String key) {
        return key.length() <= 80 ? key : key.substring(0, 80) + "...";
    }

    private static void expect(JsonReader in, JsonToken token, String type) throws IOException {
        if (in.peek() != token) throw new IllegalArgumentException("Expected " + type + " at " + in.getPath());
    }

    private static String string(JsonReader in) throws IOException {
        expect(in, JsonToken.STRING, "a string");
        return in.nextString();
    }

    private static int positive(JsonReader in, int max) throws IOException {
        expect(in, JsonToken.NUMBER, "a positive integer");
        String path = in.getPath();
        String number = in.nextString();
        try {
            int value = Integer.parseInt(number);
            if (value > 0 && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Expected an integer from 1 to " + max + " at " + path);
    }

    // Match ScriptManager.refresh's relative paths and depth. Keep spelling, case and Unicode intact.
    private static String scriptName(String value) {
        if (value.length() > 2048) throw new IllegalArgumentException("Script name is too long");
        String name = value.replace('\\', '/');
        String[] parts = name.split("/", -1);
        if (parts.length > 8 || !ScriptKinds.script(name))
            throw new IllegalArgumentException("Expected a relative script name with extension, e.g. folder/example.lua");
        for (String part : parts) {
            if (part.isBlank() || part.length() > 255 || part.startsWith(".") || part.endsWith(".") || part.endsWith(" ")
                || part.codePoints().anyMatch(c -> c < 32 || ":*?\"<>|".indexOf(c) >= 0 || Character.getType(c) == Character.SURROGATE))
                throw new IllegalArgumentException("Invalid script name. Use a path relative to scripts/");
        }
        return name;
    }

    private static String once(String previous, String value) throws Rejected {
        if (previous != null) throw new Rejected(400, "Duplicate request header");
        return value;
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c == -1 && text.isEmpty()) return null;
            if (c == '\r' && in.read() == '\n') return text.toString();
            if (c != '\t' && (c < 32 || c > 126)) throw new Rejected(400, "Invalid HTTP line");
            if (text.length() == 8192) throw new Rejected(400, "Line too long");
            text.append((char) c);
        }
    }
}
