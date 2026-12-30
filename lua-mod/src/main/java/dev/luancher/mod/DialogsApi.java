package dev.luancher.mod;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.luancher.mod.mixin.CheckboxAccessor;
import dev.luancher.mod.mixin.DialogScreenAccessor;
import dev.luancher.mod.mixin.ParsedTemplateAccessor;
import dev.luancher.mod.mixin.SliderInvoker;
import net.minecraft.client.Minecraft;
import party.iroiro.luajava.Lua;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.layouts.Layout;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogConnectionAccess;
import net.minecraft.client.gui.screens.dialog.DialogControlSet;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.client.gui.screens.dialog.DialogScreens;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.ServerLinks;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.action.Action;
import net.minecraft.server.dialog.action.CommandTemplate;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.ItemBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.BooleanInput;
import net.minecraft.server.dialog.input.InputControl;
import net.minecraft.server.dialog.input.NumberRangeInput;
import net.minecraft.server.dialog.input.SingleOptionInput;
import net.minecraft.server.dialog.input.TextInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * DialogService: the dialog windows of 1.21.6+ (server menus with text, items, inputs and buttons, the /dialog
 * command, server links). Reads the open dialog, fills its inputs and presses its buttons exactly like a click,
 * and shows a script's own dialogs (client side: their buttons call back into the script, nothing is sent).
 */
public final class DialogsApi {
    private DialogsApi() {}

    /** What the open dialog screen built: its control set, its buttons in order, its inputs by key. */
    private static final class Info {
        DialogControlSet controls;
        final List<ActionButton> buttons = new ArrayList<>();
        final Map<String, Object[]> inputs = new LinkedHashMap<>();   // key -> {LayoutElement, ValueGetter}
    }
    private static final Map<DialogScreen<?>, Info> INFO = new WeakHashMap<>();

    /** Dialogs shown by scripts: screen -> owner. A nested dialog opened from one keeps the owner. */
    private static final Map<DialogScreen<?>, Local> LOCAL = new WeakHashMap<>();
    private record Local(LuaScript owner, int id) {}
    private static int nextId = 1;

    private static Minecraft mc() { return Minecraft.getInstance(); }

    // ------------------------------------------------------------ called from DialogControlSetMixin
    public static void onControlSet(DialogScreen<?> screen, DialogControlSet set) {
        Info i = new Info();
        i.controls = set;
        INFO.put(screen, i);                                        // init() again (resize) starts a new set
    }
    public static void onButton(DialogScreen<?> screen, ActionButton b) {
        Info i = INFO.get(screen);
        if (i != null) i.buttons.add(b);
    }
    public static void onInput(DialogScreen<?> screen, String key, LayoutElement e, Action.ValueGetter g) {
        Info i = INFO.get(screen);
        if (i != null) i.inputs.put(key, new Object[]{e, g});
    }

    private static DialogScreen<?> open() {
        return mc().gui.screen() instanceof DialogScreen<?> d ? d : null;
    }
    private static DialogScreen<?> need() {
        DialogScreen<?> d = open();
        if (d == null) throw new IllegalStateException("No dialog is open");
        return d;
    }
    private static Dialog dialog(DialogScreen<?> s) { return ((DialogScreenAccessor) s).luancher$dialog(); }

    // ------------------------------------------------------------ reading
    private static String type(Dialog d) {
        Identifier k = BuiltInRegistries.DIALOG_TYPE.getKey(d.codec());
        return k == null ? "unknown" : k.getPath();
    }

    private static Map<String, Object> info(DialogScreen<?> s) {
        Dialog d = dialog(s);
        Info i = INFO.get(s);
        var c = d.common();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", (double) System.identityHashCode(s));
        m.put("Type", type(d));
        m.put("Title", c.title().getString());
        m.put("ExternalTitle", c.computeExternalTitle().getString());
        m.put("CanEscape", c.canCloseWithEscape());
        m.put("Pause", c.pause());
        m.put("AfterAction", c.afterAction().getSerializedName());
        Local local = LOCAL.get(s);
        m.put("Local", local != null);
        if (local != null) m.put("LocalId", (double) local.id);

        List<Object> body = new ArrayList<>();
        for (DialogBody b : c.body()) body.add(body(b));
        m.put("Body", body);
        StringBuilder text = new StringBuilder();
        for (DialogBody b : c.body()) {
            if (b instanceof PlainMessage p) text.append(text.isEmpty() ? "" : "\n").append(p.contents().getString());
            else if (b instanceof ItemBody ib && ib.description().isPresent())
                text.append(text.isEmpty() ? "" : "\n").append(ib.description().get().contents().getString());
        }
        m.put("Text", text.toString());

        List<Object> inputs = new ArrayList<>();
        for (Input in : c.inputs()) inputs.add(input(in, i));
        m.put("Inputs", inputs);

        List<Object> buttons = new ArrayList<>();
        if (i != null) {
            int n = 1;
            for (ActionButton b : i.buttons) buttons.add(button(b, n++));
        }
        m.put("Buttons", buttons);
        return m;
    }

    private static Map<String, Object> body(DialogBody b) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (b instanceof PlainMessage p) {
            m.put("Type", "text");
            m.put("Text", p.contents().getString());
        } else if (b instanceof ItemBody ib) {
            m.put("Type", "item");
            m.put("Item", BuiltInRegistries.ITEM.getKey(ib.item().item().value()).toString());
            m.put("Count", (double) ib.item().count());
            m.put("Name", ib.item().create().getHoverName().getString());
            m.put("Text", ib.description().map(p -> p.contents().getString()).orElse(""));
        } else {
            Identifier k = BuiltInRegistries.DIALOG_BODY_TYPE.getKey(b.mapCodec());
            m.put("Type", k == null ? "unknown" : k.getPath());
        }
        return m;
    }

    private static Map<String, Object> input(Input in, Info info) {
        Map<String, Object> m = new LinkedHashMap<>();
        InputControl c = in.control();
        m.put("Key", in.key());
        Object[] live = info == null ? null : info.inputs.get(in.key());
        if (live != null) m.put("Value", ((Action.ValueGetter) live[1]).asTemplateSubstitution());
        switch (c) {
            case TextInput t -> {
                m.put("Type", "text");
                m.put("Label", t.label().getString());
                m.put("Initial", t.initial());
                m.put("MaxLength", (double) t.maxLength());
                m.put("Multiline", t.multiline().isPresent());
            }
            case BooleanInput b -> {
                m.put("Type", "boolean");
                m.put("Label", b.label().getString());
                m.put("Initial", b.initial());
                if (live != null) m.put("Checked", checkbox(live) != null && checkbox(live).selected());
            }
            case SingleOptionInput o -> {
                m.put("Type", "option");
                m.put("Label", o.label().getString());
                List<Object> opts = new ArrayList<>();
                for (SingleOptionInput.Entry e : o.entries()) {
                    Map<String, Object> om = new LinkedHashMap<>();
                    om.put("Id", e.id());
                    om.put("Label", e.displayOrDefault().getString());
                    om.put("Initial", e.initial());
                    opts.add(om);
                }
                m.put("Options", opts);
            }
            case NumberRangeInput r -> {
                m.put("Type", "slider");
                m.put("Label", r.label().getString());
                m.put("Min", (double) r.rangeInfo().start());
                m.put("Max", (double) r.rangeInfo().end());
                r.rangeInfo().step().ifPresent(v -> m.put("Step", (double) v));
                r.rangeInfo().initial().ifPresent(v -> m.put("Initial", (double) v));
            }
            default -> {
                Identifier k = BuiltInRegistries.INPUT_CONTROL_TYPE.getKey(c.mapCodec());
                m.put("Type", k == null ? "unknown" : k.getPath());
            }
        }
        return m;
    }

    private static Map<String, Object> button(ActionButton b, int index) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Index", (double) index);
        m.put("Label", b.button().label().getString());
        b.button().tooltip().ifPresent(t -> m.put("Tooltip", t.getString()));
        if (b.action().isPresent()) {
            Action a = b.action().get();
            Identifier k = BuiltInRegistries.DIALOG_ACTION_TYPE.getKey(a.codec());
            String kind = k == null ? "unknown" : k.getPath();
            switch (a) {
                case StaticAction s -> {
                    ClickEvent e = s.value();
                    kind = e.action().getSerializedName();
                    switch (e) {
                        case ClickEvent.RunCommand r -> m.put("Command", r.command());
                        case ClickEvent.SuggestCommand r -> m.put("Command", r.command());
                        case ClickEvent.OpenUrl u -> m.put("Url", u.uri().toString());
                        case ClickEvent.CopyToClipboard cp -> m.put("Value", cp.value());
                        case ClickEvent.Custom cu -> m.put("CustomId", cu.id().toString());
                        default -> { }
                    }
                }
                case CommandTemplate t -> m.put("Command", ((ParsedTemplateAccessor) t.template()).luancher$raw());
                case CustomAll cu -> m.put("CustomId", cu.id().toString());
                default -> { }
            }
            m.put("Action", kind);
        } else {
            m.put("Action", "none");
        }
        return m;
    }

    // ------------------------------------------------------------ widgets of an input
    private static AbstractWidget widget(Object[] live, Class<?> type) {
        LayoutElement e = (LayoutElement) live[0];
        if (type.isInstance(e)) return (AbstractWidget) e;
        AbstractWidget[] found = {null};
        if (e instanceof Layout layout) layout.visitWidgets(w -> { if (found[0] == null && type.isInstance(w)) found[0] = w; });
        else e.visitWidgets(w -> { if (found[0] == null && type.isInstance(w)) found[0] = w; });
        return found[0];
    }
    private static Checkbox checkbox(Object[] live) { return (Checkbox) widget(live, Checkbox.class); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void setInput(DialogScreen<?> s, String key, Object value) {
        Info info = INFO.get(s);
        Object[] live = info == null ? null : info.inputs.get(key);
        Input in = null;
        for (Input x : dialog(s).common().inputs()) if (x.key().equals(key)) in = x;
        if (live == null || in == null) throw new IllegalArgumentException("The dialog has no input \"" + key + "\"");
        String text = value instanceof Double d && d == Math.floor(d) && !Double.isInfinite(d) ? String.valueOf(d.longValue()) : String.valueOf(value);
        switch (in.control()) {
            case TextInput t -> {
                AbstractWidget w = widget(live, EditBox.class);
                if (w instanceof EditBox box) box.setValue(text);
                else if (widget(live, MultiLineEditBox.class) instanceof MultiLineEditBox box) box.setValue(text);
                else throw new IllegalStateException("The text box of \"" + key + "\" was not found");
            }
            case BooleanInput b -> {
                Checkbox c = checkbox(live);
                if (c == null) throw new IllegalStateException("The checkbox of \"" + key + "\" was not found");
                boolean on = value instanceof Boolean bo ? bo : !(text.equals("0") || text.equalsIgnoreCase("false") || text.isEmpty());
                ((CheckboxAccessor) c).luancher$setSelected(on);
            }
            case SingleOptionInput o -> {
                CycleButton cb = (CycleButton) widget(live, CycleButton.class);
                if (cb == null) throw new IllegalStateException("The option button of \"" + key + "\" was not found");
                SingleOptionInput.Entry pick = null;
                for (SingleOptionInput.Entry e : o.entries()) if (e.id().equals(text)) pick = e;
                if (pick == null) for (SingleOptionInput.Entry e : o.entries())
                    if (e.displayOrDefault().getString().equalsIgnoreCase(text)) pick = e;
                if (pick == null && value instanceof Double d && d >= 1 && d <= o.entries().size()) pick = o.entries().get(d.intValue() - 1);
                if (pick == null) throw new IllegalArgumentException("\"" + key + "\" has no option \"" + text + "\"");
                cb.setValue(pick);
            }
            case NumberRangeInput r -> {
                AbstractSliderButton sl = (AbstractSliderButton) widget(live, AbstractSliderButton.class);
                if (sl == null) throw new IllegalStateException("The slider of \"" + key + "\" was not found");
                double v;
                try { v = Double.parseDouble(text); } catch (NumberFormatException e) { throw new IllegalArgumentException("\"" + key + "\" takes a number"); }
                float start = r.rangeInfo().start(), end = r.rangeInfo().end();
                double frac = end == start ? 0 : (v - start) / (end - start);
                ((SliderInvoker) sl).luancher$setValue(Math.max(0, Math.min(1, frac)));
            }
            default -> throw new IllegalArgumentException("Input \"" + key + "\" cannot be set");
        }
    }

    private static ActionButton findButton(DialogScreen<?> s, Lua l) {
        Info info = INFO.get(s);
        if (info == null || info.buttons.isEmpty()) throw new IllegalStateException("The dialog has no buttons");
        if (l.isNumber(1)) {
            int n = (int) l.toNumber(1);
            if (n < 1 || n > info.buttons.size()) throw new IllegalArgumentException("Button " + n + " does not exist (the dialog has " + info.buttons.size() + ")");
            return info.buttons.get(n - 1);
        }
        String want = str(l, 1);
        for (ActionButton b : info.buttons) if (b.button().label().getString().equals(want)) return b;
        String low = want.toLowerCase(Locale.ROOT);
        for (ActionButton b : info.buttons) if (b.button().label().getString().toLowerCase(Locale.ROOT).contains(low)) return b;
        throw new IllegalArgumentException("No button \"" + want + "\" in the dialog");
    }

    // ------------------------------------------------------------ dialogs shown by scripts
    /** Connection for a script's own dialog: its custom buttons go back to the script, nothing is sent for them. */
    private record LocalAccess(LuaScript owner, int id) implements DialogConnectionAccess {
        @Override public void disconnect(Component reason) { }
        @Override public void runCommand(String command, Screen after) {
            var c = mc().getConnection();
            if (c != null) c.sendCommand(command.startsWith("/") ? command.substring(1) : command);
            mc().gui.setScreen(after);
        }
        @Override public void openDialog(Holder<Dialog> dialog, Screen after) { show(dialog.value(), owner, id, after); }
        @Override public void sendCustomAction(Identifier action, Optional<Tag> payload) {
            if (!owner.isRunning()) return;
            Object data = payload.map(NbtApi::toLua).orElse(null);
            owner.queue("dialogaction", (double) id, action.getNamespace().equals("luancher") ? action.getPath() : action.toString(), data);
        }
        @Override public ServerLinks serverLinks() {
            var c = mc().getConnection();
            return c == null ? ServerLinks.EMPTY : c.serverLinks();
        }
    }

    private static void show(Dialog d, LuaScript owner, int id, Screen previous) {
        DialogScreen<?> screen = DialogScreens.createFromData(d, previous, new LocalAccess(owner, id));
        if (screen == null) throw new IllegalArgumentException("This kind of dialog cannot be shown");
        LOCAL.put(screen, new Local(owner, id));
        mc().gui.setScreen(screen);
    }

    /** True while one of the script's own dialogs is on screen (it keeps the execution running). */
    static boolean owns(LuaScript s) {
        DialogScreen<?> now = open();
        Local v = now == null ? null : LOCAL.get(now);
        return v != null && v.owner == s;
    }

    private static DialogScreen<?> shownLast;
    private static Local shownLocal;

    /** Every client tick: tells the owner when its dialog went away (button, Esc, another screen). */
    static void tick() {
        DialogScreen<?> now = open();
        // DialogControlSet holds its DialogScreen strongly, so weak keys alone cannot release old dialogs.
        if (INFO.size() > (now == null ? 0 : 1)) INFO.keySet().removeIf(screen -> !inDialogChain(screen, now));
        if (now == shownLast) return;
        if (shownLocal != null && (now == null || LOCAL.get(now) == null || LOCAL.get(now).id != shownLocal.id)) {
            if (shownLocal.owner.isRunning()) shownLocal.owner.queue("dialogclosed", (double) shownLocal.id);
        }
        shownLast = now;
        shownLocal = now == null ? null : LOCAL.get(now);
    }

    private static boolean inDialogChain(DialogScreen<?> screen, Screen current) {
        while (current instanceof DialogScreen<?> dialog) {
            if (dialog == screen) return true;
            current = dialog.previousScreen();
        }
        return false;
    }

    static void releaseOwnedBy(LuaScript s) {
        DialogScreen<?> now = open();
        if (now != null && LOCAL.get(now) != null && LOCAL.get(now).owner == s) mc().gui.setScreen(now.previousScreen());
        LOCAL.entrySet().removeIf(entry -> {
            if (entry.getValue().owner != s) return false;
            INFO.remove(entry.getKey());
            return true;
        });
        if (shownLocal != null && shownLocal.owner == s) {
            shownLocal = null;
            shownLast = null;
        }
    }

    // ------------------------------------------------------------ natives
    static void register(Map<String, LuaApi.Native> n) {
        n.put("dialogGet", (sc, l) -> {
            DialogScreen<?> s = open();
            return s == null ? NIL : of(info(s));
        });
        n.put("dialogClick", (sc, l) -> {
            DialogScreen<?> s = need();
            ActionButton b = findButton(s, l);
            Info info = INFO.get(s);
            s.runAction(info.controls.bindAction(b.action()).get());   // the same as the button's own click
            return NONE;
        });
        n.put("dialogSet", (sc, l) -> {
            DialogScreen<?> s = need();
            Object v = l.isBoolean(2) ? (Object) l.toBoolean(2) : l.isNumber(2) ? (Object) l.toNumber(2) : str(l, 2);
            setInput(s, str(l, 1), v);
            return NONE;
        });
        n.put("dialogClose", (sc, l) -> {
            DialogScreen<?> s = need();
            if (l.toBoolean(1)) mc().gui.setScreen(s.previousScreen());   // quietly, without the dialog's cancel action
            else s.onClose();                                              // like Esc
            return NONE;
        });
        // dialogShow(json) -> id: a dialog in the vanilla format (the /dialog command's JSON), client side
        n.put("dialogShow", (sc, l) -> {
            var conn = mc().getConnection();
            if (conn == null) throw new IllegalStateException("The player is not on a server or world");
            RegistryOps<com.google.gson.JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, conn.registryAccess());
            Dialog d = Dialog.DIRECT_CODEC.parse(ops, JsonParser.parseString(str(l, 1)))
                .getOrThrow(err -> new IllegalArgumentException("Bad dialog: " + err));
            int id = nextId++;
            Screen prev = mc().gui.screen();
            if (prev instanceof DialogScreen<?> ds && LOCAL.get(ds) != null) prev = ds.previousScreen();
            show(d, sc, id, prev);
            return of((double) id);
        });
    }
}
