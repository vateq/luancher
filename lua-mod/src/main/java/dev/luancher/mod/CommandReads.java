package dev.luancher.mod;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.commands.synchronization.ArgumentTypeInfos;
import net.minecraft.core.registries.BuiltInRegistries;
import party.iroiro.luajava.Lua;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** One request slot per Lua state. Parsing for completion never dispatches the command. */
final class CommandReads {
    private int sequence;
    private WeakReference<Object> world;
    private CompletableFuture<Suggestions> result, remote;
    private long started;

    static void register(Map<String, LuaApi.Native> n) {
        var requests = new CommandReads();
        n.put("commandChildren", (sc, l) -> absent() ? NIL :
            children(l, mc().player.connection.getCommands().getRoot(), str(l, 3)));
        n.put("commandRequest", (sc, l) -> requests.request(l));
        n.put("commandPoll", (sc, l) -> requests.poll(integer(l, 1, 1, Integer.MAX_VALUE), l.toBoolean(2)));
    }

    static Object[] children(Lua l, CommandNode<?> node, String path) {
        if (path.length() > 1024) throw new IllegalArgumentException("Command path exceeds 1024 characters");
        if (!path.isBlank()) {
            String[] parts = path.strip().split(" +", 33);
            if (parts.length > 32) throw new IllegalArgumentException("Command path exceeds 32 nodes");
            for (String part : parts) {
                if (node.getRedirect() != null) node = node.getRedirect();
                node = node.getChild(part);
                if (node == null) return of(null, "unknown_path");
            }
        }
        if (node.getRedirect() != null) node = node.getRedirect();
        return page(l, 128, node.getChildren().iterator(), CommandReads::describe);
    }

    static Map<String, Object> describe(CommandNode<?> node) {
        var row = new LinkedHashMap<String, Object>();
        row.put("Name", node.getName());
        row.put("Executable", node.getCommand() != null);
        var target = node.getRedirect();
        if (target != null) row.put("Redirect", target.getName());
        row.put("Children", (target == null ? node : target).getChildren().size());
        if (node instanceof ArgumentCommandNode<?, ?> arg) {
            row.put("Kind", "Argument");
            var type = arg.getType();
            if (ArgumentTypeInfos.isClassRecognized(type.getClass())) {
                var id = BuiltInRegistries.COMMAND_ARGUMENT_TYPE.getKey(ArgumentTypeInfos.byClass(type));
                if (id != null) row.put("ArgumentType", id.toString());
            }
            row.put("Examples", type.getExamples().stream().limit(8).toList());
        } else row.put("Kind", "Literal");
        return row;
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<Suggestions> pending(ClientSuggestionProvider source) {
        return (CompletableFuture<Suggestions>) field(ClientSuggestionProvider.class, source, "pendingSuggestionsFuture");
    }

    static StringReader input(String command) {
        if (!command.startsWith("/") || command.length() > 256 || command.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Expected a single /command up to 256 characters");
        var reader = new StringReader(command);
        reader.skip();
        return reader;
    }

    private Object[] request(Lua l) {
        if (absent()) return of(null, "no_world");
        if (mc().gui.screen() instanceof ChatScreen) return of(null, "chat_open");
        var connection = mc().player.connection;
        var source = connection.getSuggestionsProvider();
        if (result != null) {
            if (world.get() == mc().level && !expired()) return of(null, "busy");
            release();
        }
        // Vanilla cancels any in-flight custom suggestions when starting another request.
        var previous = pending(source);
        if (previous != null && !previous.isDone()) return of(null, "busy");
        var dispatcher = connection.getCommands();
        var parsed = dispatcher.parse(input(str(l, 1)), source);
        started = System.nanoTime();
        result = dispatcher.getCompletionSuggestions(parsed);
        world = new WeakReference<>(mc().level);
        remote = pending(source);
        if (remote == previous) remote = null;
        // A stopped script will never poll again. Bound the lifetime of the provider's future too.
        if (remote != null) remote.orTimeout(5, TimeUnit.SECONDS);
        sequence = sequence == Integer.MAX_VALUE ? 1 : sequence + 1;
        return poll(sequence, false);
    }

    private boolean expired() { return System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(5); }

    private void release() {
        if (remote != null && !remote.isDone()) remote.cancel(false);
        result = remote = null;
        world = null;
    }

    private Object[] poll(int ticket, boolean cancel) {
        if (result == null || ticket != sequence) return of(null, "cancelled");
        if (absent() || world.get() != mc().level) {
            release();
            return of(null, "world_changed");
        }
        if (cancel || expired()) {
            release();
            return of(null, "timeout");
        }
        if (result.isCompletedExceptionally() || (remote != null && remote.isCompletedExceptionally())) {
            release();
            return of(null, "cancelled");
        }
        if (!result.isDone()) return of(null, "pending", ticket);
        try {
            var entries = result.join().getList();
            var row = InterfaceReads.suggestions(entries, 0, 0, ticket, false);
            row.remove("Selected");
            row.remove("FirstVisible");
            return of(row);
        } finally {
            release();
        }
    }
}
