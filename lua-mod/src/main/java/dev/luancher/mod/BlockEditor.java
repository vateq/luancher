package dev.luancher.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The ScratchCode block editor inside Minecraft: the same blocks as the launcher (their look comes from the launcher's
 * blockdefs.js, run by {@link JsBridge}), the same .blocks.lua files, and the same Lua (made by the launcher's
 * generator). Drag blocks from the categories on the left, snap them together, click a field to change it,
 * right click a block for more. Ctrl+S saves, F5 saves and runs.
 */
final class BlockEditor extends ScriptTab {
    private final Minecraft mc = Minecraft.getInstance();
    private final Font font = mc.font;

    // ------------------------------------------------------------------ block looks (shared, loaded once)
    private static JsonObject DEFS;
    private static JsonArray CATEGORIES;
    private static String MARK = "--[==[SCRATCHCODE", END = "]==]";
    private static CompletableFuture<String> defsFuture;
    private static String defsError;

    static void loadDefs() {
        if (DEFS == null && defsFuture == null) defsFuture = JsBridge.call("defs");
    }

    private static boolean defsReady() {
        if (DEFS != null) return true;
        loadDefs();
        if (defsFuture.isDone()) {
            try {
                JsonObject o = JsonParser.parseString(defsFuture.join()).getAsJsonObject();
                DEFS = o.getAsJsonObject("defs");
                CATEGORIES = o.getAsJsonArray("categories");
                MARK = o.get("mark").getAsString();
                END = o.get("end").getAsString();
            } catch (Exception e) {
                defsError = JsBridge.error(e);
                defsFuture = null;
            }
        }
        return DEFS != null;
    }

    // ------------------------------------------------------------------ the blocks
    static final class Blk {
        String type, id;
        JsonObject fields = new JsonObject();
        JsonElement extra;
        final LinkedHashMap<String, Blk> inputs = new LinkedHashMap<>();
        final Map<String, JsonObject> shadowOf = new HashMap<>();
        Blk next;
        boolean shadow;
        int x, y;
        JsonObject rest = new JsonObject();   // what we do not edit (comments, collapsed...), saved again as it was
        // layout
        Shape shape;
        int w, h, ax, ay;
        final List<Part> parts = new ArrayList<>();
        final List<int[]> bands = new ArrayList<>();   // {y, h, full?1:0}
    }

    /** A piece of a block row: label, field, value input or statement input (the C opening). */
    record Part(char kind, String name, int x, int y, int w, int h, String text) {}

    static final class Item {
        final char kind;   // L label, D dropdown, T text, N number, V variable, I value input, C checkbox
        final String name;
        final String text;
        final JsonArray options;
        final JsonElement check;
        Item(char kind, String name, String text, JsonArray options, JsonElement check) {
            this.kind = kind; this.name = name; this.text = text; this.options = options; this.check = check;
        }
    }

    static final class Row {
        final List<Item> items = new ArrayList<>();
        String stmt;
    }

    static final class Shape {
        final List<Row> rows = new ArrayList<>();
        boolean output, prev, next, top;
        JsonElement outCheck;
        int colour = 0xFF5B67A5;
        String tooltip = "";
    }

    private final List<Blk> tops = new ArrayList<>();
    private final List<String[]> variables = new ArrayList<>();   // {name, id}
    private boolean loaded;
    private String loadProblem;
    private String originalText;
    private boolean modified;

    // view
    private int x0, y0, width, height;
    private double panX = 30, panY = 20, zoom = 1.0;
    private static final int CAT_W = 96, FLY_W = 178, LUA_W_MIN = 220;
    private static final float FLY_Z = 0.78f;
    private int category = 0;             // index into the flat category list
    private final List<int[]> catRows = new ArrayList<>();   // {flat index, y}
    private final List<JsonObject> flatCats = new ArrayList<>();
    private final List<Integer> catDepth = new ArrayList<>();
    private boolean servicesOpen;
    private int catScroll, flyScroll;
    private final List<Blk> flyBlocks = new ArrayList<>();
    private final List<int[]> flyButtons = new ArrayList<>();   // {x, y, w, h, action}
    private final List<String> flyButtonLabels = new ArrayList<>();
    private int flyFor = -1;
    private String flyLabel;
    private boolean showLua;
    private String luaText = "";
    private int luaScroll;
    private CompletableFuture<String> luaFuture;
    private long luaDirtyAt;

    // interaction
    private Blk selected;
    private Blk dragging;
    private double dragDX, dragDY;
    private boolean dragFromFly;
    private Blk pressBlock;
    private Part pressPart;
    private double pressX, pressY;
    private boolean panning;
    private double panStartX, panStartY, panOrigX, panOrigY;
    private Cand candidate;
    private Blk editBlk;
    private String editField;
    private StringBuilder editBuf;
    private Menu menu;
    private Prompt prompt;
    private String status = "";
    private long statusUntil;
    private final ArrayDeque<String> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private static JsonObject clipboard;

    record Menu(int x, int y, List<String> labels, Consumer<Integer> pick) {}

    static final class Prompt {
        final String title;
        final StringBuilder text;
        final Consumer<String> done;
        Prompt(String title, String text, Consumer<String> done) { this.title = title; this.text = new StringBuilder(text); this.done = done; }
    }

    record Cand(int kind, Blk target, String input, int x, int y) {}   // kind 0 value input, 1 after a block, 2 statement input

    BlockEditor(String relName) {
        this.fileName = relName;
        loadDefs();
        try {
            String content = ScriptManager.disk().readIfPresent(relName);
            originalText = content == null ? "" : content.replace("\r\n", "\n");
        } catch (Exception e) {
            originalText = "";
            loadProblem = "Could not read the file: " + e.getMessage();
        }
    }

    /** A new, empty block script file. */
    static String emptyFile(String name) {
        try {
            return JsBridge.callNow("blocksFile", "{\"blocks\":{\"languageVersion\":0,\"blocks\":[]}}", name);
        } catch (Exception e) {
            return "-- " + name + "\n";
        }
    }

    private void ensureLoaded() {
        if (loaded || !defsReady()) return;
        loaded = true;
        int i = originalText.lastIndexOf(MARK);
        if (i < 0) {
            if (!originalText.isBlank() && loadProblem == null) loadProblem = "This file has no blocks. Switch it to mLua to edit it as code.";
            return;
        }
        int j = originalText.indexOf(END, i);
        try {
            JsonObject state = JsonParser.parseString(originalText.substring(i + MARK.length(), j < 0 ? originalText.length() : j)).getAsJsonObject();
            loadState(state);
        } catch (Exception e) {
            loadProblem = "The blocks in this file are damaged: " + e.getMessage();
        }
    }

    private void loadState(JsonObject state) {
        tops.clear();
        variables.clear();
        if (state.has("variables")) {
            for (JsonElement v : state.getAsJsonArray("variables")) {
                JsonObject o = v.getAsJsonObject();
                variables.add(new String[]{o.get("name").getAsString(), o.get("id").getAsString()});
            }
        }
        JsonObject blocks = state.has("blocks") ? state.getAsJsonObject("blocks") : null;
        if (blocks != null && blocks.has("blocks")) {
            for (JsonElement b : blocks.getAsJsonArray("blocks")) tops.add(fromJson(b.getAsJsonObject(), false));
        }
    }

    // ------------------------------------------------------------------ JSON <-> blocks
    private Blk fromJson(JsonObject o, boolean shadow) {
        Blk b = new Blk();
        b.type = o.get("type").getAsString();
        b.id = o.has("id") ? o.get("id").getAsString() : newId();
        b.shadow = shadow;
        if (o.has("fields")) b.fields = o.getAsJsonObject("fields").deepCopy();
        if (o.has("extraState")) b.extra = o.get("extraState").deepCopy();
        b.x = o.has("x") ? (int) o.get("x").getAsDouble() : 0;
        b.y = o.has("y") ? (int) o.get("y").getAsDouble() : 0;
        for (String k : o.keySet()) {
            if (!List.of("type", "id", "fields", "extraState", "x", "y", "inputs", "next").contains(k)) b.rest.add(k, o.get(k).deepCopy());
        }
        if (o.has("inputs")) {
            JsonObject ins = o.getAsJsonObject("inputs");
            for (String name : ins.keySet()) {
                JsonObject conn = ins.getAsJsonObject(name);
                if (conn.has("shadow")) b.shadowOf.put(name, conn.getAsJsonObject("shadow").deepCopy());
                if (conn.has("block")) b.inputs.put(name, fromJson(conn.getAsJsonObject("block"), false));
                else if (conn.has("shadow")) b.inputs.put(name, fromJson(conn.getAsJsonObject("shadow"), true));
            }
        }
        if (o.has("next")) {
            JsonObject n = o.getAsJsonObject("next");
            if (n.has("block")) b.next = fromJson(n.getAsJsonObject("block"), false);
        }
        ensureFields(b);
        return b;
    }

    private JsonObject toJson(Blk b, boolean withNext, boolean top) {
        JsonObject o = new JsonObject();
        o.addProperty("type", b.type);
        o.addProperty("id", b.id);
        if (top) { o.addProperty("x", b.x); o.addProperty("y", b.y); }
        for (String k : b.rest.keySet()) o.add(k, b.rest.get(k).deepCopy());
        if (b.extra != null) o.add("extraState", b.extra.deepCopy());
        if (b.fields.size() > 0) o.add("fields", b.fields.deepCopy());
        JsonObject ins = new JsonObject();
        for (Map.Entry<String, Blk> e : b.inputs.entrySet()) {
            JsonObject conn = new JsonObject();
            Blk c = e.getValue();
            if (c.shadow) conn.add("shadow", toJson(c, true, false));
            else {
                JsonObject sh = b.shadowOf.get(e.getKey());
                if (sh != null) conn.add("shadow", sh.deepCopy());
                conn.add("block", toJson(c, true, false));
            }
            ins.add(e.getKey(), conn);
        }
        for (Map.Entry<String, JsonObject> e : b.shadowOf.entrySet()) {
            if (!b.inputs.containsKey(e.getKey())) {
                JsonObject conn = new JsonObject();
                conn.add("shadow", e.getValue().deepCopy());
                ins.add(e.getKey(), conn);
            }
        }
        if (ins.size() > 0) o.add("inputs", ins);
        if (withNext && b.next != null) {
            JsonObject n = new JsonObject();
            n.add("block", toJson(b.next, true, false));
            o.add("next", n);
        }
        return o;
    }

    private JsonObject state() {
        JsonObject s = new JsonObject();
        JsonObject blocks = new JsonObject();
        blocks.addProperty("languageVersion", 0);
        JsonArray arr = new JsonArray();
        for (Blk b : tops) arr.add(toJson(b, true, true));
        blocks.add("blocks", arr);
        s.add("blocks", blocks);
        if (!variables.isEmpty()) {
            JsonArray vs = new JsonArray();
            for (String[] v : variables) { JsonObject o = new JsonObject(); o.addProperty("name", v[0]); o.addProperty("id", v[1]); vs.add(o); }
            s.add("variables", vs);
        }
        return s;
    }

    private static String newId() { return UUID.randomUUID().toString().replace("-", "").substring(0, 20); }

    private void newIds(Blk b) {
        b.id = newId();
        for (Blk c : b.inputs.values()) newIds(c);
        if (b.next != null) newIds(b.next);
    }

    private Blk copy(Blk b, boolean withNext) {
        Blk c = fromJson(toJson(b, withNext, false), b.shadow);
        newIds(c);
        return c;
    }

    // ------------------------------------------------------------------ shapes from the definitions
    private static int colourOf(JsonElement c) {
        try {
            if (c == null || c.isJsonNull()) return 0xFF888888;
            String s = c.getAsString();
            if (s.startsWith("#")) return 0xFF000000 | Integer.parseInt(s.substring(1), 16);
            return hsv(Double.parseDouble(s), 0.45, 0.65);
        } catch (Exception e) {
            return 0xFF888888;
        }
    }

    private static int hsv(double h, double s, double v) {
        h = ((h % 360) + 360) % 360;
        double c = v * s, x = c * (1 - Math.abs((h / 60) % 2 - 1)), m = v - c;
        double r, g, b;
        if (h < 60) { r = c; g = x; b = 0; } else if (h < 120) { r = x; g = c; b = 0; } else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; } else if (h < 300) { r = x; g = 0; b = c; } else { r = c; g = 0; b = x; }
        return 0xFF000000 | ((int) Math.round((r + m) * 255) << 16) | ((int) Math.round((g + m) * 255) << 8) | (int) Math.round((b + m) * 255);
    }

    private JsonObject extraObj(Blk b) {
        return b.extra != null && b.extra.isJsonObject() ? b.extra.getAsJsonObject() : new JsonObject();
    }

    private Shape shapeOf(Blk b) {
        JsonObject def = DEFS == null ? null : (DEFS.has(b.type) ? DEFS.getAsJsonObject(b.type) : null);
        Shape s = new Shape();
        if (def == null) {
            // a block the game does not know how to draw: its type, its fields and its inputs
            s.colour = 0xFF6B7280;
            Row r = new Row();
            r.items.add(new Item('L', null, b.type, null, null));
            for (String f : b.fields.keySet()) r.items.add(new Item('L', null, f + ": " + fieldText(b, f), null, null));
            s.rows.add(r);
            for (Map.Entry<String, Blk> e : b.inputs.entrySet()) {
                if (isValueBlock(e.getValue())) r.items.add(new Item('I', e.getKey(), null, null, null));
                else { r.stmt = e.getKey(); r = new Row(); s.rows.add(r); }
            }
            s.prev = s.next = true;
            s.tooltip = "This block can only be changed in the launcher. It still works.";
            return s;
        }
        s.colour = colourOf(def.get("colour"));
        s.output = def.has("output");
        s.outCheck = def.get("output");
        s.prev = def.has("previousStatement");
        s.next = def.has("nextStatement");
        s.tooltip = def.has("tooltip") && def.get("tooltip").isJsonPrimitive() ? def.get("tooltip").getAsString() : "";
        String special = def.has("special") ? def.get("special").getAsString() : null;
        JsonObject ex = extraObj(b);
        if (special != null) {
            switch (special) {
                case "if" -> {
                    int n = ex.has("elseIfCount") ? ex.get("elseIfCount").getAsInt() : 0;
                    for (int i = 0; i <= n; i++) {
                        Row r = new Row();
                        r.items.add(new Item('L', null, i == 0 ? "if" : "else if", null, null));
                        r.items.add(new Item('I', "IF" + i, null, null, new JsonPrimitive("Boolean")));
                        r.items.add(new Item('L', null, "then", null, null));
                        r.stmt = "DO" + i;
                        s.rows.add(r);
                    }
                    if (ex.has("hasElse") && ex.get("hasElse").getAsBoolean()) {
                        Row r = new Row();
                        r.items.add(new Item('L', null, "else", null, null));
                        r.stmt = "ELSE";
                        s.rows.add(r);
                    }
                }
                case "join", "list" -> {
                    int n = ex.has("itemCount") ? ex.get("itemCount").getAsInt() : (special.equals("join") ? 2 : 3);
                    Row r = new Row();
                    r.items.add(new Item('L', null, n == 0 ? (special.equals("join") ? "empty text" : "create empty list") : (special.equals("join") ? "create text with" : "create list with"), null, null));
                    for (int i = 0; i < n; i++) r.items.add(new Item('I', "ADD" + i, null, null, null));
                    s.rows.add(r);
                }
                case "def" -> {
                    Row r = new Row();
                    boolean returns = def.has("returns");
                    r.items.add(new Item('L', null, "to", null, null));
                    r.items.add(new Item('T', "NAME", "do something", null, null));
                    List<String> ps = params(b);
                    if (!ps.isEmpty()) r.items.add(new Item('L', null, "with: " + String.join(", ", ps), null, null));
                    if (!(ex.has("hasStatements") && !ex.get("hasStatements").getAsBoolean())) r.stmt = "STACK";
                    s.rows.add(r);
                    if (returns) {
                        Row r2 = new Row();
                        r2.items.add(new Item('L', null, "return", null, null));
                        r2.items.add(new Item('I', "RETURN", null, null, null));
                        s.rows.add(r2);
                    }
                    s.top = true;
                }
                case "call" -> {
                    Row r = new Row();
                    r.items.add(new Item('L', null, ex.has("name") ? ex.get("name").getAsString() : "?", null, null));
                    List<String> ps = params(b);
                    if (!ps.isEmpty()) r.items.add(new Item('L', null, "with:", null, null));
                    for (int i = 0; i < ps.size(); i++) {
                        r.items.add(new Item('L', null, ps.get(i), null, null));
                        r.items.add(new Item('I', "ARG" + i, null, null, null));
                    }
                    s.rows.add(r);
                }
                default -> { }
            }
            if (!s.output && !s.prev && !s.next) s.top = true;
            return s;
        }
        Row row = new Row();
        s.rows.add(row);
        for (int m = 0; def.has("message" + m); m++) {
            String msg = def.get("message" + m).getAsString();
            JsonArray args = def.has("args" + m) ? def.getAsJsonArray("args" + m) : new JsonArray();
            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("%(\\d+)").matcher(msg);
            int last = 0;
            while (true) {
                boolean found = mt.find();
                String text = msg.substring(last, found ? mt.start() : msg.length()).trim();
                if (!text.isEmpty()) row.items.add(new Item('L', null, text, null, null));
                if (!found) break;
                last = mt.end();
                int idx = Integer.parseInt(mt.group(1)) - 1;
                if (idx < 0 || idx >= args.size()) continue;
                JsonObject a = args.get(idx).getAsJsonObject();
                String t = a.has("type") ? a.get("type").getAsString() : "";
                String name = a.has("name") ? a.get("name").getAsString() : null;
                switch (t) {
                    case "input_value" -> row.items.add(new Item('I', name, null, null, a.get("check")));
                    case "input_statement" -> { row.stmt = name; row = new Row(); s.rows.add(row); }
                    case "input_dummy", "input_end_row" -> { row = new Row(); s.rows.add(row); }
                    case "field_dropdown" -> row.items.add(new Item('D', name, null, a.getAsJsonArray("options"), null));
                    case "field_input" -> row.items.add(new Item('T', name, a.has("text") ? a.get("text").getAsString() : "", null, null));
                    case "field_number" -> row.items.add(new Item('N', name, a.has("value") ? a.get("value").getAsString() : "0", null, null));
                    case "field_variable" -> row.items.add(new Item('V', name, a.has("variable") ? a.get("variable").getAsString() : "item", null, null));
                    case "field_checkbox" -> row.items.add(new Item('C', name, null, null, null));
                    case "field_label", "field_label_serializable" -> row.items.add(new Item('L', null, a.has("text") ? a.get("text").getAsString() : "", null, null));
                    default -> { }
                }
            }
            if (def.has("message" + (m + 1))) { if (!row.items.isEmpty() || row.stmt != null) { row = new Row(); s.rows.add(row); } }
        }
        s.rows.removeIf(r -> r.items.isEmpty() && r.stmt == null);
        if (!s.output && !s.prev && !s.next) s.top = true;
        return s;
    }

    private List<String> params(Blk b) {
        List<String> out = new ArrayList<>();
        JsonObject ex = extraObj(b);
        if (ex.has("params")) for (JsonElement p : ex.getAsJsonArray("params")) out.add(p.isJsonObject() ? p.getAsJsonObject().get("name").getAsString() : p.getAsString());
        return out;
    }

    private boolean isValueBlock(Blk b) {
        if (DEFS == null || !DEFS.has(b.type)) return false;
        return DEFS.getAsJsonObject(b.type).has("output");
    }

    /** Fields a new block needs (first dropdown option, default text, a variable). */
    private void ensureFields(Blk b) {
        if (DEFS == null) return;
        Shape s = shapeOf(b);
        for (Row r : s.rows) {
            for (Item it : r.items) {
                if (it.name == null || b.fields.has(it.name)) continue;
                switch (it.kind) {
                    case 'D' -> { if (it.options != null && !it.options.isEmpty()) b.fields.addProperty(it.name, it.options.get(0).getAsJsonArray().get(1).getAsString()); }
                    case 'T' -> b.fields.addProperty(it.name, it.text == null ? "" : it.text);
                    case 'N' -> b.fields.addProperty(it.name, numberOr(it.text, 0));
                    case 'V' -> { JsonObject v = new JsonObject(); v.addProperty("id", variableId(defaultVarName(b.type, it.text))); b.fields.add(it.name, v); }
                    case 'C' -> b.fields.addProperty(it.name, false);
                    default -> { }
                }
            }
        }
    }

    private static String defaultVarName(String type, String text) {
        if ("controls_for".equals(type)) return "i";
        if ("controls_forEach".equals(type)) return "j";
        return text == null || text.isEmpty() ? "item" : text;
    }

    private static double numberOr(String s, double d) { try { return Double.parseDouble(s); } catch (Exception e) { return d; } }

    private String variableId(String name) {
        for (String[] v : variables) if (v[0].equalsIgnoreCase(name)) return v[1];
        String id = newId();
        variables.add(new String[]{name, id});
        return id;
    }

    private String variableName(String id) {
        for (String[] v : variables) if (v[1].equals(id)) return v[0];
        return "?";
    }

    private String fieldText(Blk b, String name) {
        JsonElement f = b.fields.get(name);
        if (f == null || f.isJsonNull()) return "";
        if (f.isJsonObject()) return f.getAsJsonObject().has("id") ? variableName(f.getAsJsonObject().get("id").getAsString()) : "?";
        if (f.getAsJsonPrimitive().isNumber()) {
            double d = f.getAsDouble();
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf(d);
        }
        return f.getAsString();
    }

    private String dropdownLabel(Item it, String value) {
        if (it.options != null) for (JsonElement o : it.options) {
            JsonArray a = o.getAsJsonArray();
            if (a.get(1).getAsString().equals(value)) return a.get(0).isJsonPrimitive() ? a.get(0).getAsString() : value;
        }
        return value;
    }

    // ------------------------------------------------------------------ layout
    private static final int PAD = 4, GAP = 3, ROWH = 15, ARM = 10, SLOTW = 16, SLOTH = 11, BOTTOM = 7, HAT = 5;

    private int tw(String s) { return Ui.width(font, s); }

    private void layout(Blk b) {
        Shape s = shapeOf(b);
        b.shape = s;
        b.parts.clear();
        b.bands.clear();
        int y = s.top && !s.output ? HAT : 0;
        if (y > 0) b.bands.add(new int[]{0, y, 1});
        int maxW = s.output ? 20 : 44;
        for (int ri = 0; ri < s.rows.size(); ri++) {
            Row r = s.rows.get(ri);
            int[] ws = new int[r.items.size()], hs = new int[r.items.size()];
            int rowH = ROWH;
            for (int i = 0; i < r.items.size(); i++) {
                Item it = r.items.get(i);
                switch (it.kind) {
                    case 'L' -> { ws[i] = tw(it.text); hs[i] = 8; }
                    case 'I' -> {
                        Blk c = b.inputs.get(it.name);
                        if (c != null) { layout(c); ws[i] = c.w; hs[i] = c.h; } else { ws[i] = SLOTW; hs[i] = SLOTH; }
                    }
                    case 'C' -> { ws[i] = 9; hs[i] = 9; }
                    default -> {
                        String t = displayField(b, it);
                        ws[i] = tw(t) + (it.kind == 'D' || it.kind == 'V' ? 14 : 8);
                        hs[i] = 11;
                    }
                }
                rowH = Math.max(rowH, hs[i] + 4);
            }
            int x = PAD;
            for (int i = 0; i < r.items.size(); i++) {
                Item it = r.items.get(i);
                int py = y + (rowH - hs[i]) / 2;
                b.parts.add(new Part(it.kind, it.name, x, py, ws[i], hs[i], it.kind == 'L' ? it.text : null));
                x += ws[i] + GAP;
            }
            maxW = Math.max(maxW, x - GAP + PAD);
            b.bands.add(new int[]{y, rowH, 1});
            y += rowH;
            if (r.stmt != null) {
                Blk c = b.inputs.get(r.stmt);
                int sh = c == null ? 12 : stackLayout(c);
                b.parts.add(new Part('S', r.stmt, ARM, y, 0, sh, null));
                b.bands.add(new int[]{y, sh, 0});
                y += sh;
                if (ri == s.rows.size() - 1) { b.bands.add(new int[]{y, BOTTOM, 1}); y += BOTTOM; }
            }
        }
        b.w = maxW;
        b.h = Math.max(y, ROWH);
    }

    private String displayField(Blk b, Item it) {
        String v = fieldText(b, it.name);
        if (b == editBlk && it.name != null && it.name.equals(editField)) return editBuf + "_";
        if (it.kind == 'D') return dropdownLabel(it, v);
        return v.isEmpty() ? " " : v;
    }

    /** Lays out a stack (the block and the ones below it); returns its height. */
    private int stackLayout(Blk b) {
        int h = 0;
        for (Blk c = b; c != null; c = c.next) { layout(c); h += c.h; }
        return h;
    }

    private void place(Blk b, int ax, int ay) {
        b.ax = ax;
        b.ay = ay;
        for (Part p : b.parts) {
            if (p.name == null) continue;
            if (p.kind == 'I' || p.kind == 'S') {
                Blk c = b.inputs.get(p.name);
                if (c != null) place(c, ax + p.x, ay + p.y);
            }
        }
        if (b.next != null) place(b.next, ax, ay + b.h);
    }

    private void layoutAll() {
        for (Blk b : tops) { stackLayout(b); place(b, b.x, b.y); }
        if (dragging != null) { stackLayout(dragging); place(dragging, dragging.x, dragging.y); }
    }

    // ------------------------------------------------------------------ geometry of the editor
    void setBounds(int x, int y, int w, int h) { x0 = x; y0 = y; width = w; height = h; }

    private int catX() { return x0; }

    private int flyX() { return x0 + CAT_W; }

    private int wsX() { return x0 + CAT_W + FLY_W; }

    private int luaW() { return showLua ? Math.max(LUA_W_MIN, (width - CAT_W - FLY_W) * 2 / 5) : 0; }

    private int wsW() { return width - CAT_W - FLY_W - luaW(); }

    private int wsH() { return height - 12; }

    private double toWX(double mx) { return (mx - wsX() - panX) / zoom; }

    private double toWY(double my) { return (my - y0 - panY) / zoom; }

    private boolean inWorkspace(double mx, double my) { return Ui.inside(mx, my, wsX(), y0, wsW(), wsH()); }

    boolean modified() { return modified; }

    // ------------------------------------------------------------------ drawing
    void render(GuiGraphicsExtractor g, int mx, int my) {
        Ui.panel(g, x0, y0, width, height, 0xFF0F1218);
        if (!defsReady()) {
            Ui.text(g, font, defsError != null ? "Could not load the blocks: " + defsError : "Loading the blocks…", x0 + 10, y0 + 10, defsError != null ? Ui.DANGER : Ui.MUTED);
            return;
        }
        ensureLoaded();
        buildCategories();
        layoutAll();
        // workspace
        int wx = wsX(), ww = wsW(), wh = wsH();
        g.enableScissor(wx, y0, wx + ww, y0 + wh);
        try {
            drawGrid(g, wx, ww, wh);
            g.pose().pushMatrix();
            try {
                g.pose().translate((float) (wx + panX), (float) (y0 + panY));
                g.pose().scale((float) zoom, (float) zoom);
                for (Blk b : tops) drawStack(g, b);
                if (candidate != null) drawCandidate(g);
                if (dragging != null && !dragFromFlyOver(mx)) drawStack(g, dragging);
            } finally { g.pose().popMatrix(); }
            if (tops.isEmpty() && dragging == null) {
                String hint = loadProblem != null ? loadProblem : "Drag a block from a category on the left (start with Events).";
                Ui.text(g, font, Ui.fit(font, hint, ww - 20), wx + 12, y0 + 14, loadProblem != null ? Ui.WARN : Ui.MUTED);
            }
            drawWorkspaceButtons(g, mx, my);
        } finally { g.disableScissor(); }
        drawCategories(g, mx, my);
        drawFlyout(g, mx, my);
        if (dragging != null && dragFromFlyOver(mx)) {
            // over the palette: drawn on top, it is deleted when dropped here
            g.pose().pushMatrix();
            try {
                g.pose().translate((float) (wx + panX), (float) (y0 + panY));
                g.pose().scale((float) zoom, (float) zoom);
                drawStack(g, dragging);
            } finally { g.pose().popMatrix(); }
        }
        if (showLua) drawLua(g);
        drawStatus(g);
        if (menu != null) drawMenu(g, mx, my);
        if (prompt != null) drawPrompt(g);
        String tip = tooltipAt(mx, my);
        if (tip != null && menu == null && prompt == null && dragging == null) {
            List<String> lines = Ui.wrap(font, tip, 220);
            int tx = Math.min(mx + 10, x0 + width - 230), ty = my + 12;
            g.fill(tx - 3, ty - 3, tx + 226, ty + lines.size() * 10 + 2, 0xF0141821);
            g.outline(tx - 3, ty - 3, 229, lines.size() * 10 + 5, Ui.BORDER);
            for (int i = 0; i < lines.size(); i++) Ui.text(g, font, lines.get(i), tx, ty + i * 10, Ui.TEXT);
        }
    }

    private boolean dragFromFlyOver(double mx) { return dragging != null && mx < wsX(); }

    private void drawGrid(GuiGraphicsExtractor g, int wx, int ww, int wh) {
        g.fill(wx, y0, wx + ww, y0 + wh, 0xFF0F1218);
        double step = 24 * zoom;
        if (step < 8) return;
        double ox = ((panX % step) + step) % step, oy = ((panY % step) + step) % step;
        for (double gx = wx + ox; gx < wx + ww; gx += step) {
            for (double gy = y0 + oy; gy < y0 + wh; gy += step) g.fill((int) gx, (int) gy, (int) gx + 1, (int) gy + 1, 0xFF262D3D);
        }
    }

    private static int shade(int c, double f) {
        int r = (int) Math.min(255, ((c >> 16) & 255) * f), gg = (int) Math.min(255, ((c >> 8) & 255) * f), b = (int) Math.min(255, (c & 255) * f);
        return 0xFF000000 | (r << 16) | (gg << 8) | b;
    }

    private void drawStack(GuiGraphicsExtractor g, Blk b) {
        for (Blk c = b; c != null; c = c.next) drawBlock(g, c);
    }

    private void drawBlock(GuiGraphicsExtractor g, Blk b) {
        Shape s = b.shape;
        int c = b.shadow ? shade(s.colour, 1.35) : s.colour;
        int dark = shade(c, 0.7);
        int x = b.ax, y = b.ay;
        if (s.output) {
            g.fill(x + 2, y, x + b.w - 2, y + b.h, c);
            g.fill(x, y + 2, x + b.w, y + b.h - 2, c);
            g.fill(x + 1, y + 1, x + b.w - 1, y + b.h - 1, c);
            g.fill(x - 2, y + b.h / 2 - 3, x, y + b.h / 2 + 3, c);   // the plug on the left
        } else {
            for (int[] band : b.bands) {
                int bw = band[2] == 1 ? b.w : ARM;
                g.fill(x, y + band[0], x + bw, y + band[0] + band[1], c);
            }
            if (s.top) g.fill(x, y, x + Math.min(b.w, 70), y + 2, shade(c, 1.25));
            if (s.prev) g.fill(x + 8, y, x + 18, y + 2, dark);
            if (s.next) g.fill(x + 8, y + b.h, x + 18, y + b.h + 2, c);
            // edges
            g.fill(x, y + b.h - 1, x + b.w, y + b.h, dark);
            for (int[] band : b.bands) if (band[2] == 0) {
                g.fill(x + ARM - 1, y + band[0], x + ARM, y + band[0] + band[1], dark);
                g.fill(x + ARM, y + band[0] - 1, x + b.w, y + band[0], dark);
            }
        }
        if (b == selected) g.outline(x - 1, y - 1, b.w + 2, b.h + 2, 0xFFFFD84A);
        for (Part p : b.parts) {
            int px = x + p.x, py = y + p.y;
            switch (p.kind) {
                case 'L' -> Ui.text(g, font, p.text, px, py, 0xFFFFFFFF);
                case 'I' -> {
                    Blk ch = b.inputs.get(p.name);
                    if (ch == null) {
                        g.fill(px, py, px + p.w, py + p.h, shade(c, 0.55));
                        g.fill(px - 2, py + p.h / 2 - 2, px, py + p.h / 2 + 2, shade(c, 0.55));
                    } else drawBlock(g, ch);
                }
                case 'S' -> {
                    Blk ch = b.inputs.get(p.name);
                    if (ch != null) drawStack(g, ch);
                }
                case 'C' -> {
                    g.fill(px, py, px + 9, py + 9, 0xFFFFFFFF);
                    if ("true".equals(fieldText(b, p.name))) Ui.text(g, font, "✓", px + 1, py, 0xFF101010);
                }
                default -> {
                    boolean light = p.kind == 'T' || p.kind == 'N';
                    g.fill(px, py, px + p.w, py + p.h, light ? 0xFFFFFFFF : shade(c, 0.75));
                    Item it = itemOf(b, p.name);
                    String t = it == null ? fieldText(b, p.name) : displayField(b, it);
                    Ui.text(g, font, t, px + 4, py + 2, light ? 0xFF1A1A1A : 0xFFFFFFFF);
                    if (!light) Ui.text(g, font, "▾", px + p.w - 8, py + 2, 0xFFFFFFFF);
                    if (b == editBlk && p.name.equals(editField)) g.outline(px - 1, py - 1, p.w + 2, p.h + 2, 0xFFFFD84A);
                }
            }
        }
    }

    private Item itemOf(Blk b, String name) {
        if (b.shape == null || name == null) return null;
        for (Row r : b.shape.rows) for (Item it : r.items) if (name.equals(it.name)) return it;
        return null;
    }

    private void drawCandidate(GuiGraphicsExtractor g) {
        Cand c = candidate;
        if (c.kind == 0) g.outline(c.x - 2, c.y - 2, 20, 15, 0xFFFFFFFF);
        else g.fill(c.x, c.y - 1, c.x + 40, c.y + 2, 0xFFFFFFFF);
    }

    // ---- left: categories
    private void buildCategories() {
        if (!flatCats.isEmpty() && flatCatsOpen == servicesOpen) return;
        flatCats.clear();
        catDepth.clear();
        for (JsonElement e : CATEGORIES) {
            JsonObject c = e.getAsJsonObject();
            flatCats.add(c);
            catDepth.add(0);
            if (c.has("sub") && c.getAsJsonArray("sub").size() > 0 && servicesOpen) {
                for (JsonElement s : c.getAsJsonArray("sub")) { flatCats.add(s.getAsJsonObject()); catDepth.add(1); }
            }
        }
        flatCatsOpen = servicesOpen;
        if (category >= flatCats.size()) category = 0;
    }

    private boolean flatCatsOpen;

    private void drawCategories(GuiGraphicsExtractor g, int mx, int my) {
        int x = catX(), h = wsH();
        g.fill(x, y0, x + CAT_W, y0 + h, 0xFF151922);
        g.enableScissor(x, y0, x + CAT_W, y0 + h);
        try {
            catRows.clear();
            int y = y0 + 3 - catScroll;
            for (int i = 0; i < flatCats.size(); i++) {
                JsonObject c = flatCats.get(i);
                int d = catDepth.get(i);
                boolean sel = i == category;
                boolean hover = Ui.inside(mx, my, x, y, CAT_W, 12);
                if (sel) g.fill(x, y, x + CAT_W, y + 12, 0xFF2B3346); else if (hover) g.fill(x, y, x + CAT_W, y + 12, 0xFF1E2430);
                g.fill(x + 3 + d * 8, y + 2, x + 6 + d * 8, y + 10, colourOf(c.get("colour")));
                String name = c.get("name").getAsString();
                boolean hasSub = c.has("sub") && c.getAsJsonArray("sub").size() > 0;
                if (hasSub) name = (servicesOpen ? "▾ " : "▸ ") + name;
                Ui.text(g, font, Ui.fit(font, name, CAT_W - 12 - d * 8), x + 9 + d * 8, y + 2, sel ? Ui.TEXT : 0xFFC8CDD8);
                catRows.add(new int[]{i, y});
                y += 12;
            }
        } finally { g.disableScissor(); }
    }

    // ---- the blocks of the chosen category
    private void buildFlyout() {
        if (flyFor == category && flyBlocks.size() + flyButtons.size() > 0 && !flyDirty) return;
        flyDirty = false;
        flyFor = category;
        flyBlocks.clear();
        flyButtons.clear();
        flyButtonLabels.clear();
        flyLabel = null;
        if (flatCats.isEmpty()) return;
        JsonObject c = flatCats.get(category);
        String custom = c.has("custom") ? c.get("custom").getAsString() : null;
        if (c.has("label")) flyLabel = c.get("label").getAsString();
        if ("VARIABLE".equals(custom)) {
            flyButtonLabels.add("New variable…");
            for (String[] v : variables) {
                flyBlocks.add(varBlock("variables_set", v[1]));
                flyBlocks.add(varBlock("math_change", v[1]));
                flyBlocks.add(varBlock("variables_get", v[1]));
            }
        } else if ("PROCEDURE".equals(custom)) {
            flyButtonLabels.add("New function…");
            flyButtonLabels.add("New function with a result…");
            for (Blk t : tops) {
                if (!t.type.startsWith("procedures_def")) continue;
                JsonObject ex = new JsonObject();
                ex.addProperty("name", fieldText(t, "NAME"));
                JsonArray ps = new JsonArray();
                for (String p : params(t)) ps.add(p);
                ex.add("params", ps);
                JsonObject o = new JsonObject();
                o.addProperty("type", t.type.equals("procedures_defreturn") ? "procedures_callreturn" : "procedures_callnoreturn");
                o.add("extraState", ex);
                flyBlocks.add(fromJson(o, false));
            }
            JsonObject o = new JsonObject();
            o.addProperty("type", "procedures_ifreturn");
            flyBlocks.add(fromJson(o, false));
        } else if (c.has("blocks")) {
            for (JsonElement e : c.getAsJsonArray("blocks")) {
                JsonObject o = e.getAsJsonObject().deepCopy();
                o.remove("kind");
                try { flyBlocks.add(fromJson(o, false)); } catch (Exception ignored) { }
            }
        }
        // stack them in a column
        int y = 6 + flyButtonLabels.size() * 18 + (flyLabel != null ? Ui.wrap(font, flyLabel, (int) ((FLY_W - 12) / FLY_Z)).size() * 10 + 4 : 0);
        for (Blk b : flyBlocks) {
            stackLayout(b);
            b.x = 8;
            b.y = y;
            place(b, b.x, b.y);
            y += b.h + 8;
        }
        flyHeight = y;
    }

    private boolean flyDirty;
    private int flyHeight;

    private Blk varBlock(String type, String varId) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        JsonObject f = new JsonObject();
        JsonObject v = new JsonObject();
        v.addProperty("id", varId);
        f.add("VAR", v);
        o.add("fields", f);
        if (!type.equals("variables_get")) {
            JsonObject ins = new JsonObject();
            JsonObject conn = new JsonObject();
            JsonObject sh = new JsonObject();
            sh.addProperty("type", "math_number");
            JsonObject nf = new JsonObject();
            nf.addProperty("NUM", type.equals("math_change") ? 1 : 0);
            sh.add("fields", nf);
            conn.add("shadow", sh);
            ins.add(type.equals("math_change") ? "DELTA" : "VALUE", conn);
            o.add("inputs", ins);
        }
        return fromJson(o, false);
    }

    private void drawFlyout(GuiGraphicsExtractor g, int mx, int my) {
        buildFlyout();
        int fx = flyX(), h = wsH();
        g.fill(fx, y0, fx + FLY_W, y0 + h, 0xFF1B2030);
        g.fill(fx + FLY_W - 1, y0, fx + FLY_W, y0 + h, Ui.BORDER);
        g.enableScissor(fx, y0, fx + FLY_W - 1, y0 + h);
        try {
            int by = y0 + 4 - flyScroll;
            for (int i = 0; i < flyButtonLabels.size(); i++) {
                boolean hover = Ui.inside(mx, my, fx + 6, by, FLY_W - 14, 14);
                Ui.button(g, font, fx + 6, by, FLY_W - 14, 14, flyButtonLabels.get(i), hover, 0);
                by += 18;
            }
            g.pose().pushMatrix();
            try {
                g.pose().translate((float) fx, (float) (y0 - flyScroll));
                g.pose().scale(FLY_Z, FLY_Z);
                if (flyLabel != null) {
                    List<String> lines = Ui.wrap(font, flyLabel, (int) ((FLY_W - 12) / FLY_Z));
                    int ly = (int) ((4 + flyButtonLabels.size() * 18) / FLY_Z);
                    for (int i = 0; i < lines.size(); i++) Ui.text(g, font, lines.get(i), 8, ly + i * 10, Ui.MUTED);
                }
                for (Blk b : flyBlocks) drawStack(g, b);
            } finally { g.pose().popMatrix(); }
            if (flyBlocks.isEmpty() && flyButtonLabels.isEmpty()) Ui.text(g, font, "No blocks here", fx + 8, y0 + 8, Ui.MUTED);
        } finally { g.disableScissor(); }
    }

    private void drawWorkspaceButtons(GuiGraphicsExtractor g, int mx, int my) {
        String[] labels = {showLua ? "Hide Lua" : "Lua", "Tidy", "−", "+"};
        int x = wsX() + wsW() - 6;
        for (int i = labels.length - 1; i >= 0; i--) {
            int w = Math.max(16, tw(labels[i]) + 10);
            x -= w;
            wsButtons[i] = new int[]{x, y0 + 4, w, 14};
            Ui.button(g, font, x, y0 + 4, w, 14, labels[i], Ui.inside(mx, my, x, y0 + 4, w, 14), 0);
            x -= 3;
        }
    }

    private final int[][] wsButtons = new int[4][];

    private void drawLua(GuiGraphicsExtractor g) {
        int lw = luaW(), lx = x0 + width - lw, h = wsH();
        g.fill(lx, y0, lx + lw, y0 + h, 0xFF0B0E13);
        g.fill(lx, y0, lx + 1, y0 + h, Ui.BORDER);
        if (luaFuture != null && luaFuture.isDone()) {
            try { luaText = luaFuture.join(); } catch (Exception e) { luaText = "-- " + JsBridge.error(e); }
            luaFuture = null;
        }
        if (luaDirtyAt > 0 && System.currentTimeMillis() - luaDirtyAt > 350 && luaFuture == null) {
            luaDirtyAt = 0;
            luaFuture = JsBridge.call("blocksLua", state().toString());
        }
        g.enableScissor(lx + 1, y0, lx + lw, y0 + h);
        try {
            String[] lines = luaText.split("\n", -1);
            int lh = 9;
            int first = Math.max(0, luaScroll);
            for (int i = first; i < lines.length; i++) {
                int y = y0 + 4 + (i - first) * lh;
                if (y > y0 + h) break;
                String l = lines[i];
                int col = l.trim().startsWith("--") ? 0xFF6A7387 : 0xFFD7DBE6;
                g.pose().pushMatrix();
                try {
                    g.pose().translate(lx + 5, y);
                    g.pose().scale(0.85f, 0.85f);
                    Ui.code(g, font, l, 0, 0, col);
                } finally { g.pose().popMatrix(); }
            }
        } finally { g.disableScissor(); }
    }

    private void drawStatus(GuiGraphicsExtractor g) {
        int y = y0 + height - 11;
        String msg = System.currentTimeMillis() < statusUntil ? status
            : "Drag blocks in · click a field to change it · right click a block for more · Del removes · Ctrl+Z undo";
        LuaScript s = script();
        String st = Ui.fit(font, CodeEditor.statusText(s, executions()), width - 6);
        int color = s == null ? Ui.MUTED : switch (s.status()) {
            case RUNNING -> s.errorKind() == LuaScript.ErrorKind.CALLBACK ? Ui.WARN : Ui.ACCENT;
            case ERROR -> Ui.DANGER;
            default -> Ui.MUTED;
        };
        int room = width - tw(st) - 12;
        String error = CodeEditor.errorSummary(s);
        if (room > 12) Ui.text(g, font, Ui.fit(font, error == null ? msg : error, room), x0 + 3, y,
            error != null ? Ui.DANGER : System.currentTimeMillis() < statusUntil ? Ui.ACCENT : Ui.MUTED);
        Ui.text(g, font, st, x0 + width - tw(st) - 3, y, color);
    }

    private void drawMenu(GuiGraphicsExtractor g, int mx, int my) {
        int w = 40;
        for (String l : menu.labels) w = Math.max(w, tw(l) + 12);
        int x = Math.min(menu.x, x0 + width - w - 2), y = Math.min(menu.y, y0 + height - menu.labels.size() * 12 - 4);
        menuBox = new int[]{x, y, w, menu.labels.size() * 12 + 4};
        g.fill(x, y, x + w, y + menuBox[3], 0xF8141821);
        g.outline(x, y, w, menuBox[3], Ui.BLUE);
        for (int i = 0; i < menu.labels.size(); i++) {
            int ry = y + 2 + i * 12;
            if (Ui.inside(mx, my, x, ry, w, 12)) g.fill(x + 1, ry, x + w - 1, ry + 12, 0xFF2B3D66);
            Ui.text(g, font, menu.labels.get(i), x + 6, ry + 2, Ui.TEXT);
        }
    }

    private int[] menuBox;

    private void drawPrompt(GuiGraphicsExtractor g) {
        int w = 240, h = 52, x = x0 + (width - w) / 2, y = y0 + height / 3;
        g.fill(x0, y0, x0 + width, y0 + height, 0x88000000);
        Ui.panel(g, x, y, w, h, 0xFF1A1F2B);
        Ui.text(g, font, prompt.title, x + 8, y + 7, Ui.TEXT);
        g.fill(x + 8, y + 20, x + w - 8, y + 34, 0xFF0F1218);
        g.outline(x + 8, y + 20, w - 16, 14, Ui.BLUE);
        Ui.text(g, font, Ui.fit(font, prompt.text + "_", w - 24), x + 12, y + 23, Ui.TEXT);
        Ui.text(g, font, "Enter: OK · Esc: cancel", x + 8, y + 39, Ui.MUTED);
    }

    private String tooltipAt(int mx, int my) {
        if (!defsReady()) return null;
        if (mx >= flyX() && mx < flyX() + FLY_W) {
            Blk b = flyHit(mx, my);
            return b != null && b.shape != null && !b.shape.tooltip.isEmpty() ? b.shape.tooltip : null;
        }
        if (inWorkspace(mx, my) && hoverSince(mx, my)) {
            Object[] h = hit(toWX(mx), toWY(my));
            if (h != null && h[1] == null) {
                Blk b = (Blk) h[0];
                return b.shape != null && !b.shape.tooltip.isEmpty() ? b.shape.tooltip : null;
            }
        }
        return null;
    }

    private int hoverX, hoverY;
    private long hoverAt;

    private boolean hoverSince(int mx, int my) {
        if (mx != hoverX || my != hoverY) { hoverX = mx; hoverY = my; hoverAt = System.currentTimeMillis(); return false; }
        return System.currentTimeMillis() - hoverAt > 700;
    }

    // ------------------------------------------------------------------ finding blocks
    /** {block, part or null} under a workspace point; children before parents, the last drawn first. */
    private Object[] hit(double wx, double wy) {
        for (int i = tops.size() - 1; i >= 0; i--) {
            Object[] h = hitStack(tops.get(i), wx, wy);
            if (h != null) return h;
        }
        return null;
    }

    private Object[] hitStack(Blk b, double wx, double wy) {
        for (Blk c = b; c != null; c = c.next) {
            Object[] h = hitBlock(c, wx, wy);
            if (h != null) return h;
        }
        return null;
    }

    private Object[] hitBlock(Blk b, double wx, double wy) {
        for (Part p : b.parts) {
            if (p.name == null) continue;
            Blk c = b.inputs.get(p.name);
            if (c != null && (p.kind == 'I' || p.kind == 'S')) {
                Object[] h = p.kind == 'I' ? hitBlock(c, wx, wy) : hitStack(c, wx, wy);
                if (h != null) return h;
            }
        }
        for (Part p : b.parts) {
            if (p.kind == 'D' || p.kind == 'T' || p.kind == 'N' || p.kind == 'V' || p.kind == 'C') {
                if (Ui.inside(wx, wy, b.ax + p.x, b.ay + p.y, p.w, p.h)) return new Object[]{b, p};
            }
        }
        for (int[] band : b.bands) {
            int bw = band[2] == 1 ? b.w : ARM;
            if (Ui.inside(wx, wy, b.ax, b.ay + band[0], bw, band[1])) return new Object[]{b, null};
        }
        if (b.shape != null && b.shape.output && Ui.inside(wx, wy, b.ax, b.ay, b.w, b.h)) return new Object[]{b, null};
        return null;
    }

    private Blk flyHit(double mx, double my) {
        double fx = (mx - flyX()) / FLY_Z, fy = (my - y0 + flyScroll) / FLY_Z;
        for (Blk b : flyBlocks) {
            Object[] h = hitBlock(b, fx, fy);
            if (h != null) {
                // the whole palette block, not the child that was hit
                return b;
            }
        }
        return null;
    }

    /** The block that holds b (in an input or as its next), and where; null for a top block. */
    private Object[] parentOf(Blk b) {
        for (Blk t : tops) {
            Object[] r = parentIn(t, b);
            if (r != null) return r;
        }
        return null;
    }

    private Object[] parentIn(Blk p, Blk b) {
        for (Blk c = p; c != null; c = c.next) {
            if (c.next == b) return new Object[]{c, null};
            for (Map.Entry<String, Blk> e : c.inputs.entrySet()) {
                if (e.getValue() == b) return new Object[]{c, e.getKey()};
                Object[] r = parentIn(e.getValue(), b);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Takes b (and the blocks below it) out of where it is. */
    private void detach(Blk b) {
        if (tops.remove(b)) return;
        Object[] p = parentOf(b);
        if (p == null) return;
        Blk parent = (Blk) p[0];
        String input = (String) p[1];
        if (input == null) parent.next = null;
        else {
            parent.inputs.remove(input);
            JsonObject sh = parent.shadowOf.get(input);
            if (sh != null) parent.inputs.put(input, fromJson(sh, true));
        }
    }

    private static Blk last(Blk b) { while (b.next != null) b = b.next; return b; }

    private void collect(Blk b, List<Blk> out) {
        for (Blk c = b; c != null; c = c.next) {
            out.add(c);
            for (Blk i : c.inputs.values()) collect(i, out);
        }
    }

    private List<Blk> allBlocks() {
        List<Blk> out = new ArrayList<>();
        for (Blk t : tops) collect(t, out);
        return out;
    }

    // ------------------------------------------------------------------ snapping
    private static boolean fits(JsonElement out, JsonElement in) {
        if (out == null || out.isJsonNull() || in == null || in.isJsonNull()) return true;
        List<String> a = checks(out), b = checks(in);
        for (String s : a) if (b.contains(s)) return true;
        return false;
    }

    private static List<String> checks(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsString());
        else if (e.isJsonPrimitive()) out.add(e.getAsString());
        return out;
    }

    private Cand findCandidate() {
        if (dragging == null || dragging.shape == null) return null;
        Shape ds = dragging.shape;
        Cand best = null;
        double bestD = 20 * 20;
        Blk lastOfDrag = last(dragging);
        for (Blk b : allBlocks()) {
            if (b.shape == null) continue;
            if (ds.output) {
                for (Part p : b.parts) {
                    if (p.kind != 'I') continue;
                    Blk cur = b.inputs.get(p.name);
                    if (cur != null && !cur.shadow) continue;
                    Item it = itemOf(b, p.name);
                    if (!fits(ds.outCheck, it == null ? null : it.check)) continue;
                    double d = sq(dragging.ax - (b.ax + p.x), dragging.ay - (b.ay + p.y));
                    if (d < bestD) { bestD = d; best = new Cand(0, b, p.name, b.ax + p.x, b.ay + p.y); }
                }
            } else if (ds.prev) {
                boolean canInsert = lastOfDrag.shape != null && lastOfDrag.shape.next;
                if (b.shape.next && (b.next == null || canInsert)) {
                    double d = sq(dragging.ax - b.ax, dragging.ay - (b.ay + b.h));
                    if (d < bestD) { bestD = d; best = new Cand(1, b, null, b.ax, b.ay + b.h); }
                }
                for (Part p : b.parts) {
                    if (p.kind != 'S') continue;
                    if (b.inputs.get(p.name) != null && !canInsert) continue;
                    double d = sq(dragging.ax - (b.ax + p.x), dragging.ay - (b.ay + p.y));
                    if (d < bestD) { bestD = d; best = new Cand(2, b, p.name, b.ax + p.x, b.ay + p.y); }
                }
            }
        }
        return best;
    }

    private static double sq(double dx, double dy) { return dx * dx + dy * dy; }

    private void connect(Cand c, Blk b) {
        switch (c.kind) {
            case 0 -> {
                Blk cur = c.target.inputs.get(c.input);
                if (cur != null && cur.shadow && !c.target.shadowOf.containsKey(c.input)) c.target.shadowOf.put(c.input, toJson(cur, false, false));
                c.target.inputs.put(c.input, b);
            }
            case 1 -> { last(b).next = c.target.next; c.target.next = b; }
            case 2 -> { last(b).next = c.target.inputs.get(c.input); c.target.inputs.put(c.input, b); }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ changes
    private void snapshot() {
        undo.push(state().toString());
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
    }

    private void changed() {
        modified = true;
        flyDirty = true;
        luaDirtyAt = System.currentTimeMillis();
    }

    private void flash(String msg) {
        status = msg;
        statusUntil = System.currentTimeMillis() + 3500;
    }

    private void undoRedo(boolean isUndo) {
        ArrayDeque<String> from = isUndo ? undo : redo, to = isUndo ? redo : undo;
        if (from.isEmpty()) return;
        to.push(state().toString());
        loadState(JsonParser.parseString(from.pop()).getAsJsonObject());
        selected = null;
        changed();
    }

    private void deleteBlock(Blk b) {
        if (b == null || b.shadow) return;
        snapshot();
        Blk after = b.next;
        Object[] p = parentOf(b);
        detach(b);
        // the blocks below it stay where they were
        b.next = null;
        if (after != null) {
            if (p != null && p[1] == null) ((Blk) p[0]).next = after;
            else if (p != null) ((Blk) p[0]).inputs.put((String) p[1], after);
            else { after.x = b.x; after.y = b.y; tops.add(after); }
        }
        if (selected == b) selected = null;
        changed();
    }

    private void duplicate(Blk b) {
        if (b == null) return;
        snapshot();
        Blk c = copy(b, false);
        c.x = b.ax + 20;
        c.y = b.ay + 20;
        tops.add(c);
        selected = c;
        changed();
    }

    private void tidy() {
        snapshot();
        int y = 20;
        for (Blk t : tops) {
            stackLayout(t);
            t.x = 20;
            t.y = y;
            int h = 0;
            for (Blk c = t; c != null; c = c.next) h += c.h;
            y += h + 24;
        }
        panX = 20;
        panY = 10;
        changed();
    }

    private void moveOutInput(Blk b, String input) {
        Blk c = b.inputs.remove(input);
        if (c != null && !c.shadow) { c.x = b.ax + b.w + 20; c.y = b.ay; tops.add(c); }
    }

    private void blockMenu(Blk b, int mx, int my) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (!b.shadow) {
            labels.add("Duplicate"); acts.add(() -> duplicate(b));
            labels.add("Copy"); acts.add(() -> { clipboard = toJson(b, false, false); flash("Copied"); });
            labels.add("Delete"); acts.add(() -> deleteBlock(b));
        }
        JsonObject ex = extraObj(b);
        switch (b.type) {
            case "controls_if" -> {
                int n = ex.has("elseIfCount") ? ex.get("elseIfCount").getAsInt() : 0;
                boolean hasElse = ex.has("hasElse") && ex.get("hasElse").getAsBoolean();
                labels.add("Add else if"); acts.add(() -> { snapshot(); ex.addProperty("elseIfCount", n + 1); b.extra = ex; changed(); });
                if (n > 0) { labels.add("Remove the last else if"); acts.add(() -> { snapshot(); moveOutInput(b, "IF" + n); moveOutInput(b, "DO" + n); ex.addProperty("elseIfCount", n - 1); if (n - 1 == 0) ex.remove("elseIfCount"); b.extra = ex.size() == 0 ? null : ex; changed(); }); }
                if (!hasElse) { labels.add("Add else"); acts.add(() -> { snapshot(); ex.addProperty("hasElse", true); b.extra = ex; changed(); }); }
                else { labels.add("Remove else"); acts.add(() -> { snapshot(); moveOutInput(b, "ELSE"); ex.remove("hasElse"); b.extra = ex.size() == 0 ? null : ex; changed(); }); }
            }
            case "text_join", "lists_create_with" -> {
                int n = ex.has("itemCount") ? ex.get("itemCount").getAsInt() : (b.type.equals("text_join") ? 2 : 3);
                labels.add("Add an item"); acts.add(() -> { snapshot(); ex.addProperty("itemCount", n + 1); b.extra = ex; changed(); });
                if (n > 0) { labels.add("Remove the last item"); acts.add(() -> { snapshot(); moveOutInput(b, "ADD" + (n - 1)); b.shadowOf.remove("ADD" + (n - 1)); ex.addProperty("itemCount", n - 1); b.extra = ex; changed(); }); }
            }
            case "procedures_defnoreturn", "procedures_defreturn" -> {
                labels.add("Add a parameter…"); acts.add(() -> prompt = new Prompt("Parameter name", "x", name -> addParam(b, name)));
                if (!params(b).isEmpty()) { labels.add("Remove the last parameter"); acts.add(() -> removeParam(b)); }
            }
            default -> { }
        }
        if (b.shape != null && !b.shape.tooltip.isEmpty()) { labels.add("Help"); acts.add(() -> flash(b.shape.tooltip)); }
        if (labels.isEmpty()) return;
        menu = new Menu(mx, my, labels, i -> acts.get(i).run());
    }

    private void workspaceMenu(int mx, int my, double wx, double wy) {
        List<String> labels = new ArrayList<>(List.of("Tidy up", showLua ? "Hide the Lua" : "Show the Lua", "Undo", "Redo"));
        if (clipboard != null) labels.add("Paste");
        menu = new Menu(mx, my, labels, i -> {
            switch (labels.get(i)) {
                case "Tidy up" -> tidy();
                case "Undo" -> undoRedo(true);
                case "Redo" -> undoRedo(false);
                case "Paste" -> paste(wx, wy);
                default -> toggleLua();
            }
        });
    }

    private void paste(double wx, double wy) {
        if (clipboard == null) return;
        snapshot();
        Blk c = fromJson(clipboard.deepCopy(), false);
        newIds(c);
        c.x = (int) wx;
        c.y = (int) wy;
        tops.add(c);
        selected = c;
        changed();
    }

    private void toggleLua() {
        showLua = !showLua;
        luaDirtyAt = System.currentTimeMillis() - 1000;
    }

    private void addParam(Blk def, String name) {
        name = name.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (name.isEmpty()) return;
        snapshot();
        JsonObject ex = extraObj(def);
        JsonArray ps = ex.has("params") ? ex.getAsJsonArray("params") : new JsonArray();
        JsonObject p = new JsonObject();
        p.addProperty("name", name);
        p.addProperty("id", variableId(name));
        ps.add(p);
        ex.add("params", ps);
        def.extra = ex;
        updateCalls(def);
        changed();
    }

    private void removeParam(Blk def) {
        snapshot();
        JsonObject ex = extraObj(def);
        JsonArray ps = ex.getAsJsonArray("params");
        ps.remove(ps.size() - 1);
        def.extra = ex;
        updateCalls(def);
        changed();
    }

    /** Calls of a function follow its name and parameters. */
    private void updateCalls(Blk def) {
        String name = fieldText(def, "NAME");
        List<String> ps = params(def);
        for (Blk b : allBlocks()) {
            if (!b.type.startsWith("procedures_call")) continue;
            JsonObject ex = extraObj(b);
            String n = ex.has("name") ? ex.get("name").getAsString() : "";
            if (!n.equals(name) && !n.equals(renamedFrom)) continue;
            ex.addProperty("name", name);
            JsonArray arr = new JsonArray();
            for (String p : ps) arr.add(p);
            ex.add("params", arr);
            b.extra = ex;
            for (int i = ps.size(); b.inputs.containsKey("ARG" + i); i++) moveOutInput(b, "ARG" + i);
        }
        renamedFrom = null;
    }

    private String renamedFrom;

    private void newFunction(boolean returns) {
        prompt = new Prompt(returns ? "Name of the function (it gives back a value)" : "Name of the function", "do_something", name -> {
            name = name.trim().replaceAll("[^A-Za-z0-9_]", "_");
            if (name.isEmpty()) return;
            snapshot();
            JsonObject o = new JsonObject();
            o.addProperty("type", returns ? "procedures_defreturn" : "procedures_defnoreturn");
            JsonObject f = new JsonObject();
            f.addProperty("NAME", uniqueFunctionName(name));
            o.add("fields", f);
            Blk b = fromJson(o, false);
            b.x = (int) toWX(wsX() + 30);
            b.y = (int) toWY(y0 + 30);
            tops.add(b);
            changed();
        });
    }

    private String uniqueFunctionName(String name) {
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Blk t : tops) if (t.type.startsWith("procedures_def")) used.add(fieldText(t, "NAME").toLowerCase(Locale.ROOT));
        String n = name;
        for (int i = 2; used.contains(n.toLowerCase(Locale.ROOT)); i++) n = name + i;
        return n;
    }

    private void newVariable() {
        prompt = new Prompt("New variable name", "", name -> {
            name = name.trim();
            if (name.isEmpty()) return;
            snapshot();
            variableId(name);
            changed();
        });
    }

    private void fieldClicked(Blk b, Part p, int mx, int my) {
        Item it = itemOf(b, p.name);
        if (it == null) return;
        switch (it.kind) {
            case 'D' -> {
                List<String> labels = new ArrayList<>();
                List<String> values = new ArrayList<>();
                for (JsonElement o : it.options) {
                    JsonArray a = o.getAsJsonArray();
                    labels.add(a.get(0).isJsonPrimitive() ? a.get(0).getAsString() : a.get(1).getAsString());
                    values.add(a.get(1).getAsString());
                }
                menu = new Menu(mx, my, labels, i -> { snapshot(); b.fields.addProperty(p.name, values.get(i)); changed(); });
            }
            case 'V' -> {
                List<String> labels = new ArrayList<>();
                for (String[] v : variables) labels.add(v[0]);
                labels.add("New variable…");
                labels.add("Rename this variable…");
                menu = new Menu(mx, my, labels, i -> {
                    if (i < variables.size()) {
                        snapshot();
                        JsonObject v = new JsonObject();
                        v.addProperty("id", variables.get(i)[1]);
                        b.fields.add(p.name, v);
                        changed();
                    } else if (i == variables.size()) {
                        prompt = new Prompt("New variable name", "", name -> {
                            if (name.trim().isEmpty()) return;
                            snapshot();
                            JsonObject v = new JsonObject();
                            v.addProperty("id", variableId(name.trim()));
                            b.fields.add(p.name, v);
                            changed();
                        });
                    } else {
                        String id = b.fields.getAsJsonObject(p.name).get("id").getAsString();
                        prompt = new Prompt("Rename the variable", variableName(id), name -> {
                            if (name.trim().isEmpty()) return;
                            snapshot();
                            for (String[] v : variables) if (v[1].equals(id)) v[0] = name.trim();
                            changed();
                        });
                    }
                });
            }
            case 'C' -> { snapshot(); b.fields.addProperty(p.name, !"true".equals(fieldText(b, p.name))); changed(); }
            case 'T', 'N' -> {
                editBlk = b;
                editField = p.name;
                editBuf = new StringBuilder(fieldText(b, p.name));
            }
            default -> { }
        }
    }

    private void commitEdit() {
        if (editBlk == null) return;
        Blk b = editBlk;
        Item it = itemOf(b, editField);
        String v = editBuf.toString();
        snapshot();
        if (it != null && it.kind == 'N') {
            try { b.fields.addProperty(editField, Double.parseDouble(v.trim().replace(',', '.'))); }
            catch (Exception e) { flash("Not a number: " + v); }
        } else if (b.type.startsWith("procedures_def") && "NAME".equals(editField)) {
            String old = fieldText(b, "NAME");
            String nn = v.trim().replaceAll("[^A-Za-z0-9_]", "_");
            if (!nn.isEmpty() && !nn.equals(old)) {
                b.fields.addProperty("NAME", nn);
                renamedFrom = old;
                updateCalls(b);
            }
        } else b.fields.addProperty(editField, v);
        editBlk = null;
        editField = null;
        changed();
    }

    // ------------------------------------------------------------------ input
    boolean mouseClicked(MouseButtonEvent e) {
        if (!defsReady()) return true;
        double mx = e.x(), my = e.y();
        boolean left = Ui.isLeft(e);
        if (prompt != null) return true;
        if (menu != null) {
            Menu m = menu;
            menu = null;
            if (menuBox != null && Ui.inside(mx, my, menuBox[0], menuBox[1], menuBox[2], menuBox[3])) {
                int i = (int) ((my - menuBox[1] - 2) / 12);
                if (i >= 0 && i < m.labels.size()) m.pick.accept(i);
            }
            return true;
        }
        if (editBlk != null) commitEdit();
        // workspace buttons
        for (int i = 0; i < wsButtons.length; i++) {
            int[] r = wsButtons[i];
            if (r != null && Ui.inside(mx, my, r[0], r[1], r[2], r[3])) {
                switch (i) {
                    case 0 -> toggleLua();
                    case 1 -> tidy();
                    case 2 -> zoomAt(wsX() + wsW() / 2.0, y0 + wsH() / 2.0, 1 / 1.2);
                    default -> zoomAt(wsX() + wsW() / 2.0, y0 + wsH() / 2.0, 1.2);
                }
                return true;
            }
        }
        if (mx < flyX()) {
            for (int[] r : catRows) {
                if (Ui.inside(mx, my, catX(), r[1], CAT_W, 12)) {
                    JsonObject c = flatCats.get(r[0]);
                    if (c.has("sub") && c.getAsJsonArray("sub").size() > 0) servicesOpen = !servicesOpen;
                    if (r[0] < flatCats.size()) category = r[0];
                    buildCategories();
                    flyScroll = 0;
                    flyDirty = true;
                    return true;
                }
            }
            return true;
        }
        if (mx < wsX()) {
            int by = y0 + 4 - flyScroll;
            for (int i = 0; i < flyButtonLabels.size(); i++) {
                if (Ui.inside(mx, my, flyX() + 6, by, FLY_W - 14, 14)) {
                    String l = flyButtonLabels.get(i);
                    if (l.startsWith("New variable")) newVariable();
                    else newFunction(l.contains("result"));
                    return true;
                }
                by += 18;
            }
            Blk b = left ? flyHit(mx, my) : null;
            if (b != null) {
                snapshot();
                dragging = copy(b, false);
                dragFromFly = true;
                double fx = flyX() + b.ax * FLY_Z, fy = y0 - flyScroll + b.ay * FLY_Z;
                dragDX = (mx - fx) / FLY_Z;
                dragDY = (my - fy) / FLY_Z;
                dragging.x = (int) (toWX(mx) - dragDX);
                dragging.y = (int) (toWY(my) - dragDY);
            }
            return true;
        }
        if (showLua && mx >= x0 + width - luaW()) return true;
        if (!inWorkspace(mx, my)) return true;
        double wx = toWX(mx), wy = toWY(my);
        Object[] h = hit(wx, wy);
        if (!left) {
            if (h != null) blockMenu((Blk) h[0], (int) mx, (int) my);
            else workspaceMenu((int) mx, (int) my, wx, wy);
            return true;
        }
        if (h == null) {
            selected = null;
            panning = true;
            panStartX = mx; panStartY = my; panOrigX = panX; panOrigY = panY;
            return true;
        }
        pressBlock = (Blk) h[0];
        pressPart = (Part) h[1];
        pressX = mx;
        pressY = my;
        return true;
    }

    boolean mouseDragged(MouseButtonEvent e) {
        double mx = e.x(), my = e.y();
        if (panning) {
            panX = panOrigX + (mx - panStartX);
            panY = panOrigY + (my - panStartY);
            return true;
        }
        if (pressBlock != null && dragging == null && Math.abs(mx - pressX) + Math.abs(my - pressY) > 4) {
            Blk b = pressBlock;
            while (b.shadow) {
                Object[] p = parentOf(b);
                if (p == null) break;
                b = (Blk) p[0];
            }
            if (!b.shadow) {
                snapshot();
                int ax = b.ax, ay = b.ay;
                detach(b);
                dragging = b;
                dragFromFly = false;
                dragDX = toWX(pressX) - ax;
                dragDY = toWY(pressY) - ay;
                b.x = ax;
                b.y = ay;
                selected = b;
            }
            pressBlock = null;
        }
        if (dragging != null) {
            dragging.x = (int) (toWX(mx) - dragDX);
            dragging.y = (int) (toWY(my) - dragDY);
            stackLayout(dragging);
            place(dragging, dragging.x, dragging.y);
            candidate = inWorkspace(mx, my) ? findCandidate() : null;
            return true;
        }
        return true;
    }

    boolean mouseReleased(MouseButtonEvent e) {
        double mx = e.x(), my = e.y();
        panning = false;
        if (dragging != null) {
            Blk b = dragging;
            dragging = null;
            if (mx < wsX() || !inWorkspace(mx, my)) {
                // dropped on the palette: deleted
                if (!dragFromFly) flash("Deleted");
                else if (!undo.isEmpty()) undo.pop();
                candidate = null;
                if (selected == b) selected = null;
                changed();
                return true;
            }
            Cand c = candidate != null ? candidate : null;
            candidate = null;
            if (c != null) connect(c, b);
            else tops.add(b);
            selected = b;
            changed();
            return true;
        }
        if (pressBlock != null) {
            Blk b = pressBlock;
            Part p = pressPart;
            pressBlock = null;
            pressPart = null;
            if (p != null) fieldClicked(b, p, (int) mx, (int) my);
            else selected = b.shadow ? null : b;
        }
        return true;
    }

    boolean mouseScrolled(double mx, double my, double sy) {
        if (prompt != null || menu != null) return true;
        if (mx < flyX()) { catScroll = (int) Math.max(0, Math.min(Math.max(0, flatCats.size() * 12 - wsH() + 6), catScroll - sy * 14)); return true; }
        if (mx < wsX()) { flyScroll = (int) Math.max(0, Math.min(Math.max(0, flyHeight * FLY_Z - wsH() + 20), flyScroll - sy * 20)); return true; }
        if (showLua && mx >= x0 + width - luaW()) { luaScroll = (int) Math.max(0, luaScroll - sy * 3); return true; }
        panY += sy * 24;   // zoom with the + and - buttons
        return true;
    }

    private void zoomAt(double mx, double my, double f) {
        double wx = toWX(mx), wy = toWY(my);
        zoom = Math.max(0.4, Math.min(2.0, zoom * f));
        panX = mx - wsX() - wx * zoom;
        panY = my - y0 - wy * zoom;
    }

    boolean keyPressed(KeyEvent e) {
        int key = e.key();
        boolean ctrl = e.hasControlDown();
        if (prompt != null) {
            switch (key) {
                case InputConstants.KEY_ESCAPE -> prompt = null;
                case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { Prompt p = prompt; prompt = null; p.done.accept(p.text.toString()); }
                case InputConstants.KEY_BACKSPACE -> { if (prompt.text.length() > 0) prompt.text.setLength(prompt.text.offsetByCodePoints(prompt.text.length(), -1)); }
                default -> { }
            }
            return true;
        }
        if (editBlk != null) {
            switch (key) {
                case InputConstants.KEY_ESCAPE -> { editBlk = null; editField = null; }
                case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_TAB -> commitEdit();
                case InputConstants.KEY_BACKSPACE -> { if (editBuf.length() > 0) editBuf.setLength(editBuf.offsetByCodePoints(editBuf.length(), -1)); }
                default -> { if (ctrl && key == InputConstants.KEY_V) editBuf.append(mc.keyboardHandler.getClipboard().replace("\n", " ")); }
            }
            return true;
        }
        if (menu != null) { if (key == InputConstants.KEY_ESCAPE) { menu = null; return true; } }
        if (ctrl && key == InputConstants.KEY_S) { save(); return true; }
        if (key == InputConstants.KEY_F7) { flash(profileReport()); return true; }
        if (key == InputConstants.KEY_F5 || (ctrl && key == InputConstants.KEY_RETURN)) {
            run(e.hasShiftDown() && key == InputConstants.KEY_F5);
            return true;
        }
        if (ctrl && key == InputConstants.KEY_Z) { undoRedo(!e.hasShiftDown()); return true; }
        if (ctrl && key == InputConstants.KEY_Y) { undoRedo(false); return true; }
        if (ctrl && key == InputConstants.KEY_C && selected != null) { clipboard = toJson(selected, false, false); flash("Copied"); return true; }
        if (ctrl && key == InputConstants.KEY_V && clipboard != null) { paste(toWX(wsX() + 40), toWY(y0 + 40)); return true; }
        if (ctrl && key == InputConstants.KEY_D && selected != null) { duplicate(selected); return true; }
        if ((key == InputConstants.KEY_DELETE || key == InputConstants.KEY_BACKSPACE) && selected != null) { deleteBlock(selected); return true; }
        if (key == InputConstants.KEY_ESCAPE && selected != null) { selected = null; return true; }
        return false;
    }

    boolean charTyped(CharacterEvent e) {
        if (prompt != null) { if (prompt.text.length() < 80) prompt.text.append(e.codepointAsString()); return true; }
        if (editBlk != null) { if (editBuf.length() < 400) editBuf.append(e.codepointAsString()); return true; }
        return false;
    }

    // ------------------------------------------------------------------ save / run
    @Override
    String code() {
        if (!defsReady() || !loaded) return originalText;
        try {
            return JsBridge.call("blocksFile", state().toString(), nameOf(fileName)).get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Could not make the Lua of the blocks: " + JsBridge.error(e));
        }
    }

    private static String nameOf(String rel) {
        int i = rel.lastIndexOf('/');
        return i < 0 ? rel : rel.substring(i + 1);
    }

    @Override
    boolean save() {
        if (!loaded) return true;
        if (editBlk != null) commitEdit();
        try {
            String text = code();
            ScriptManager.disk().write(fileName, text.replace("\n", System.lineSeparator()), false);
            originalText = text;
            modified = false;
            ScriptManager.refresh();
            flash("Saved " + fileName);
            return true;
        } catch (Exception e) {
            flash("Could not save: " + e.getMessage());
            return false;
        }
    }

    @Override
    void run() { run(false); }

    private void run(boolean profile) {
        if (!save()) return;
        try {
            LuaScript s = ScriptManager.execute(fileName, profile);
            flash(s.lastError() == null ? (profile ? "Profiling. F7 prints timings to F9" : "Running " + fileName) : s.lastError());
        } catch (RuntimeException e) {
            flash("Could not execute: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ self-test helpers
    int blockCount() { ensureLoaded(); return allBlocks().size(); }

    String testState() { return state().toString(); }

    /** Adds a block from the palette as a top block (self-test). */
    void testAdd(String type, int x, int y) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        Blk b = fromJson(o, false);
        b.x = x;
        b.y = y;
        tops.add(b);
        changed();
    }
}
