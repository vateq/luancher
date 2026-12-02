package dev.luancher.mod;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The launcher's JavaScript (translators Lua / Python / blocks, the blocks and their Lua generator) running in game
 * with Rhino. Everything runs on one background thread: the first call loads the scripts (about a second), the
 * later ones are quick. Results come back as futures; callers pick them up on the render thread.
 */
final class JsBridge {
    private JsBridge() {}

    private static final ExecutorService THREAD = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Luancher-JS");
        t.setDaemon(true);
        return t;
    });
    private static Context cx;
    private static Scriptable scope;
    private static Scriptable api;
    private static String loadError;

    /** Starts loading in the background (the script panel calls it when it opens). */
    static void warmUp() { THREAD.submit(JsBridge::ensure); }

    private static final String GLUE = """
        var LuancherGame = {
          luaToPy: function (s) { return CodeTranslate.luaToPy(s); },
          pyToLua: function (s) { return CodeTranslate.pyToLua(s); },
          luaToBlocks: function (s) { return JSON.stringify(CodeTranslate.luaToBlocks(s)); },
          blocksFile: function (state, name) { return CodeTranslate.blocksFile(JSON.parse(state), name); },
          blocksLua: function (state) { var r = CodeTranslate.blocksToCode(JSON.parse(state)); return CodeTranslate.BLOCKS.localsLine(r.code, r.names) + r.code; },
          cleanBlocksLua: function (s) { return CodeTranslate.cleanBlocksLua(s, false); },
          checkLua: function (s) { try { luaparse.parse(s, { luaVersion: '5.1' }); return ''; } catch (e) { return String(e.message); } },
          checkPy: function (s) { try { CodeTranslate.pyToLua(s); return ''; } catch (e) { return String(e.message); } },
          defs: function () { return JSON.stringify(CodeTranslate.gameBlockDefs()); },
          translate: function (text, from, to, name) {
            var T = CodeTranslate, mark = T.BLOCKS.MARK;
            var full = from === 'blocks' ? text.split('\\n' + mark)[0] : null;
            var lua = from === 'blocks' ? T.cleanBlocksLua(full, false) : from === 'python' ? T.pyToLua(text) : text;
            var out, raw = 0;
            if (to === 'lua') out = lua;
            else if (to === 'python') out = T.luaToPy(full || lua);
            else { var r = T.luaToBlocks(lua); raw = r.raw || 0; out = T.blocksFile(r.state, name); }
            var shown = to === 'blocks' ? T.cleanBlocksLua(out.split('\\n' + mark)[0], false) : out;
            var oldShown = from === 'blocks' ? T.cleanBlocksLua(full, false) : text;
            return JSON.stringify({ text: out, shown: shown, oldShown: oldShown, raw: raw });
          }
        };
        """;

    private static synchronized void ensure() {
        if (api != null || loadError != null) return;
        long t0 = System.currentTimeMillis();
        try {
            cx = Context.enter();
            cx.setLanguageVersion(Context.VERSION_ES6);
            cx.setInterpretedMode(true);
            scope = cx.initStandardObjects();
            cx.evaluateString(scope, "var window = this;", "init", 1, null);
            String order = read("load.txt");
            for (String f : order.split("\n")) {
                f = f.trim();
                if (f.isEmpty()) continue;
                cx.evaluateString(scope, read(f), f, 1, null);
            }
            cx.evaluateString(scope, GLUE, "glue", 1, null);
            api = (Scriptable) scope.get("LuancherGame", scope);
            LuaLog.info("Luancher", "Block and translation engine ready (" + (System.currentTimeMillis() - t0) + " ms)");
        } catch (Throwable e) {
            loadError = e.getMessage() == null ? e.toString() : e.getMessage();
            LuaLog.warn("Luancher", "Could not load the translators: " + loadError);
        }
    }

    private static String read(String name) throws Exception {
        try (InputStream in = JsBridge.class.getResourceAsStream("/assets/luancher/js/" + name)) {
            if (in == null) throw new IllegalStateException("missing " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Calls LuancherGame[fn](args...) on the JS thread. Fails with the JavaScript error message. */
    static CompletableFuture<String> call(String fn, Object... args) {
        CompletableFuture<String> f = new CompletableFuture<>();
        THREAD.submit(() -> {
            try {
                ensure();
                if (api == null) throw new IllegalStateException("The translators did not load: " + loadError);
                Object m = ScriptableObject.getProperty(api, fn);
                if (!(m instanceof Function func)) throw new IllegalStateException("No function " + fn);
                Object r = func.call(cx, scope, api, args);
                f.complete(r == null || r instanceof org.mozilla.javascript.Undefined ? "" : Context.toString(r));
            } catch (RhinoException e) {
                String msg = e.details();
                if (msg == null) msg = e.getMessage();
                f.completeExceptionally(new IllegalArgumentException(msg.replaceFirst("^(Error|TypeError|SyntaxError): ", "")));
            } catch (Throwable e) {
                f.completeExceptionally(e);
            }
        });
        return f;
    }

    /** Blocks until the call is done (for the self-test and for small calls). */
    static String callNow(String fn, Object... args) throws Exception {
        try {
            return call(fn, args).get();
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception ex ? ex : new Exception(e.getCause());
        }
    }

    /** The message of a failed future. */
    static String error(Throwable t) {
        while (t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException) {
            if (t.getCause() == null) break;
            t = t.getCause();
        }
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }
}
