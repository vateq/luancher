package dev.luancher.mod;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import party.iroiro.luajava.JFunction;
import party.iroiro.luajava.lua51.Lua51;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public final class RoundSevenChecks {
    private static final Path ROOT = Path.of(System.getProperty("worktree"));

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void menu() throws Exception {
        var natives = new HashMap<String, LuaApi.Native>();
        CommandReads.register(natives);
        ChangeReads.register(natives);
        CatalogReads.register(natives);
        check(natives.size() == 11, "read registration");
        try (Lua51 lua = new Lua51()) {
            lua.openLibraries();
            lua.push(1);
            for (var entry : natives.entrySet()) {
                var out = entry.getValue().call(null, lua);
                switch (entry.getKey()) {
                    case "commandRequest" -> check("no_world".equals(out[1]), entry.getKey());
                    case "commandPoll" -> check("cancelled".equals(out[1]), entry.getKey());
                    case "chatDeletions", "advancementChanges", "recipeChanges" -> check(out.length == 0, entry.getKey());
                    default -> check(out.length == 1 && out[0] == null, entry.getKey());
                }
            }
            lua.pop(1);
            var tree = new CommandDispatcher<Object>();
            var help = tree.register(LiteralArgumentBuilder.literal("help")
                .then(LiteralArgumentBuilder.literal("page").executes(c -> { throw new AssertionError("execution"); })));
            tree.register(LiteralArgumentBuilder.literal("alias").redirect(help));
            var values = (List<?>) CommandReads.children(lua, tree.getRoot(), "alias")[0];
            check(values.size() == 1 && ((Map<?,?>) values.getFirst()).get("Executable").equals(true), "redirect");
            check("unknown_path".equals(CommandReads.children(lua, tree.getRoot(), "missing")[1]), "unknown");
            var arg = RequiredArgumentBuilder.argument("topic", StringArgumentType.word()).build();
            var described = CommandReads.describe(arg);
            check(described.get("Kind").equals("Argument") && !((List<?>)described.get("Examples")).isEmpty(),
                "argument examples");
            var suggestions = tree.getCompletionSuggestions(tree.parse(CommandReads.input("/he"), new Object())).join();
            check(suggestions.getList().getFirst().getText().equals("help") && suggestions.getRange().getStart()==1,
                "local completion preserves slash");
            check(CommandReads.children(lua, tree.getRoot(), "help page")[1] == null, "literal leaf");
            check(CommandReads.input("/help ").getRemaining().equals("help "), "slash and trailing space");
            for (String invalid : List.of("help", "/a\nb", "/" + "x".repeat(256))) {
                try { CommandReads.input(invalid); throw new AssertionError("invalid input"); }
                catch (IllegalArgumentException expected) { }
            }
        }
        // Verify private names against the client jar without initializing any screens.
        for (String spec : List.of("client.gui.screens.DisconnectedScreen:details",
                "client.gui.components.ChatComponent:DELETED_CHAT_MESSAGE",
                "client.multiplayer.ClientSuggestionProvider:pendingSuggestionsFuture", "client.ClientRecipeBook:known")) {
            String[] parts = spec.split(":");
            Class.forName("net.minecraft." + parts[0], false, RoundSevenChecks.class.getClassLoader())
                .getDeclaredField(parts[1]);
        }
    }

    private static void deltas() {
        var level = new Object();
        var delta = new ChangeReads.Delta();
        check(delta.sample(level, List.of(1,2), i->i, i->i, i->i).length == 0, "first sample");
        var change = delta.sample(level, List.of(2,3), i->i, i->i*2, i->i);
        check(change[0].equals(Map.of("Added", List.of(3), "Removed", List.of(1), "Updated", List.of(2),
            "Truncated", false)), "mixed changes");
        check(delta.sample(new Object(), List.of(1), i->i, i->i, i->i).length == 0, "level switch");
        delta.clear();
        delta.sample(level, List.of(), i->i, i->i, i->i);
        var many = delta.sample(level, IntStream.range(0, 1000).boxed().toList(), i->i, i->i, i->i);
        var result = (Map<?,?>) many[0];
        check(result.get("Truncated").equals(true) && ((List<?>)result.get("Added")).size()==256, "change limit");
        check(delta.sample(level, IntStream.range(0, 1000).boxed().toList(), i->i, i->i, i->i).length == 0,
            "unchanged rows after truncated event");
        var revision = new Object();
        check(!delta.unchanged(level,revision) && delta.unchanged(level,revision)
            && !delta.unchanged(level,new Object()), "skip unchanged recipe books");
        var marker = Component.literal("deleted");
        var signature = new MessageSignature(new byte[256]);
        var old = new GuiMessage(1, Component.literal("before"), signature, null, null);
        var stable = new GuiMessage(1, Component.literal("stable"), signature, null, null);
        var inserted = new GuiMessage(2, Component.literal("new"), null, null, null);
        var replacement = new GuiMessage(1, marker, null, null, null);
        var prev = List.of(old,stable);
        var current = List.of(inserted,replacement,stable);
        var deleted = ChangeReads.History.deleted(prev, current, marker);
        check(deleted.size() == 1 && "before".equals(((Map<?,?>)deleted.getFirst()).get("Text")), "deletion");
        check(ChangeReads.History.deleted(current,current,marker).isEmpty(), "duplicate deletion");
        check(ChangeReads.History.deleted(prev,List.of(),marker).isEmpty(), "clear");
        check(ChangeReads.History.deleted(prev,List.of(inserted,stable),marker).isEmpty(), "eviction");
    }

    private static LuaScript execute(Path file, String source, String variant) throws Exception {
        var owner = new LuaScript(file.getFileName().toString(), file, false);
        var status = LuaScript.class.getDeclaredField("status");
        status.setAccessible(true);
        status.set(owner, LuaScript.Status.RUNNING);
        var lua = new Lua51();
        owner.lua = lua;
        try {
            lua.openLibraries();
            LuaApi.pushNatives(owner, lua);
            lua.setGlobal("OFFLINE_OWNER");
            // Give each key a stable synthetic number, never load a physical input backend.
            Map<String,Integer> codes = new HashMap<>();
            lua.push((JFunction) l -> {
                owner.watchKey(codes.computeIfAbsent(l.toString(1), k -> codes.size()+1), l.isNoneOrNil(2) || l.toBoolean(2));
                return 0;
            });
            lua.setGlobal("OFFLINE_WATCH");
            lua.push(ROOT.toString() + "/");
            lua.setGlobal("WORKTREE");
            lua.push(variant);
            lua.setGlobal("VARIANT");
            lua.push("scripts/" + file.getFileName());
            lua.setGlobal("TEST_NAME");
            lua.push(Files.readString(file));
            lua.setGlobal("TEST_CODE");
            lua.run(source);
            return owner;
        } catch (Throwable error) {
            owner.kill(null);
            throw error;
        }
    }

    private static Object resources(LuaScript owner, String phase) {
        var lua = owner.lua;
        lua.getGlobal("cycle");
        lua.push(phase);
        lua.pCall(1, 1);
        int binds = (int)lua.toNumber(-1);
        lua.pop(1);
        var keys = (Map<?,?>) ClientReads.field(LuaScript.class, owner, "keyWatches");
        check(keys.values().stream().mapToInt(value -> (int)value).sum() == binds, "watched keys disagree with binds");
        return List.of(Map.copyOf(keys), owner.hud.size(), UiApi.owns(owner), owner.watchAllKeys);
    }

    private static void clear(LuaScript owner) {
        if (owner == null) return;
        owner.kill(null);
        check(owner.lua == null && owner.hud.isEmpty() && owner.watchedKeys.isEmpty() && !owner.watchAllKeys
            && owner.pressedKeys.isEmpty() && !UiApi.owns(owner) && !ScriptGui.owns(owner) && !Render3D.owns(owner),
            "Clear left resources for " + owner.name);
    }

    private static void scripts() throws Exception {
        var tests = ROOT.resolve("tools/tests/lua");
        var source = Files.readString(tests.resolve("mock.lua")) + "\n" + Files.readString(tests.resolve("widgets.lua"))
            + "\n" + Files.readString(tests.resolve("lifecycle.lua"));
        int count = 0;
        try (var files = Files.list(ROOT.resolve("launcher-app/resources/scripts"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".lua")).sorted().toList()) {
                for (String variant : List.of("world","menu","transfer")) {
                    LuaScript first = null, second = null;
                    try {
                        first = execute(file,source,variant);
                        second = execute(file,source,variant);
                        for (var phase : variant.equals("transfer") ? List.of("tick","leave","join") : List.of("tick")) {
                            check(resources(first,phase).equals(resources(second,phase)), "unequal executions on " + phase);
                        }
                        boolean ui = UiApi.owns(second);
                        clear(first);
                        first = null;
                        check(ui == UiApi.owns(second), "Clear crossed owners");
                    } catch (Throwable error) {
                        throw new AssertionError(file.getFileName() + " " + variant, error);
                    } finally {
                        clear(first);
                        clear(second);
                    }
                }
                count++;
            }
        }
        check(count >= 31, "missing scripts");
        System.out.println("PASS paired Execute, Execute, Clear: " + count + " scripts, world/menu/transfer, " + count*6 + " states");
    }

    public static void main(String[] args) throws Exception {
        menu();
        deltas();
        scripts();
    }
}
