package dev.luancher.mod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/** FileService: files in scripts/workspace (configs, saved data, exports). Nothing outside that folder. */
final class FilesApi {
    private FilesApi() {}

    private static final long MAX = 16L * 1024 * 1024;

    static Path resolve(String rel) {
        Path root = ScriptManager.workspaceDir().toAbsolutePath().normalize();
        String r = rel == null ? "" : rel.replace('\\', '/');
        while (r.startsWith("/")) r = r.substring(1);
        Path p = root.resolve(r).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("FileService: only files inside scripts/workspace (" + rel + ")");
        return p;
    }

    private static IllegalStateException fail(String what, IOException e) {
        return new IllegalStateException("FileService: could not " + what + ": " + (e.getMessage() == null ? e : e.getMessage()));
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("logoSet", (sc, l) -> { ClientConfig.get().showLogo = l.toBoolean(1); ClientConfig.get().save(); return NONE; });
        n.put("logoGet", (sc, l) -> of(ClientConfig.get().showLogo));
        // themeSet(rgb): the Luancher theme colour in game (menus, logo, Lua UI defaults). themeGet() -> rgb.
        n.put("themeSet", (sc, l) -> { Ui.setAccent((int) l.toNumber(1), true); return NONE; });
        n.put("themeGet", (sc, l) -> of(Ui.ACCENT & 0xFFFFFF));
        n.put("fileRead", (sc, l) -> {
            Path p = resolve(str(l, 1));
            if (!Files.isRegularFile(p)) return NIL;
            try {
                if (Files.size(p) > MAX) throw new IllegalStateException("FileService: the file is bigger than 16 MB");
                String s = Files.readString(p, StandardCharsets.UTF_8);
                if (!s.isEmpty() && s.charAt(0) == '﻿') s = s.substring(1);
                return of(s);
            } catch (IOException e) { throw fail("read " + str(l, 1), e); }
        });
        // fileWrite(path, text, append?)
        n.put("fileWrite", (sc, l) -> {
            Path p = resolve(str(l, 1));
            String text = str(l, 2);
            if (text.length() > MAX) throw new IllegalArgumentException("FileService: text bigger than 16 MB");
            try {
                Files.createDirectories(p.getParent());
                if (l.toBoolean(3)) Files.writeString(p, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                else Files.writeString(p, text, StandardCharsets.UTF_8);
            } catch (IOException e) { throw fail("write " + str(l, 1), e); }
            return NONE;
        });
        n.put("fileExists", (sc, l) -> {
            Path p = resolve(str(l, 1));
            return of(Files.exists(p), Files.isDirectory(p));
        });
        // fileList(folder?, recursive?) -> {name, path, folder, size, modified}
        n.put("fileList", (sc, l) -> {
            Path root = ScriptManager.workspaceDir().toAbsolutePath().normalize();
            Path dir = resolve(l.isNoneOrNil(1) ? "" : str(l, 1));
            List<Object> out = new ArrayList<>();
            if (!Files.isDirectory(dir)) return of(out);
            try (Stream<Path> s = l.toBoolean(2) ? Files.walk(dir, 16) : Files.list(dir)) {
                for (Path p : (Iterable<Path>) s::iterator) {
                    if (p.equals(dir)) continue;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", p.getFileName().toString());
                    m.put("path", root.relativize(p).toString().replace('\\', '/'));
                    boolean folder = Files.isDirectory(p);
                    m.put("folder", folder);
                    m.put("size", folder ? 0 : (double) Files.size(p));
                    m.put("modified", (double) Files.getLastModifiedTime(p).toMillis() / 1000.0);
                    out.add(m);
                }
            } catch (IOException e) { throw fail("list " + str(l, 1), e); }
            out.sort((a, b) -> String.valueOf(((Map<?, ?>) a).get("path")).compareToIgnoreCase(String.valueOf(((Map<?, ?>) b).get("path"))));
            return of(out);
        });
        n.put("fileMkdir", (sc, l) -> {
            try { Files.createDirectories(resolve(str(l, 1))); } catch (IOException e) { throw fail("make the folder " + str(l, 1), e); }
            return NONE;
        });
        // fileDelete(path): a file, or a folder with everything in it. Not the workspace folder itself.
        n.put("fileDelete", (sc, l) -> {
            Path p = resolve(str(l, 1));
            if (p.equals(ScriptManager.workspaceDir().toAbsolutePath().normalize())) throw new IllegalArgumentException("FileService: cannot delete the workspace folder");
            if (!Files.exists(p)) return of(false);
            try (Stream<Path> s = Files.walk(p)) {
                List<Path> all = new ArrayList<>(s.toList());
                java.util.Collections.reverse(all);
                for (Path x : all) Files.delete(x);
            } catch (IOException e) { throw fail("delete " + str(l, 1), e); }
            return of(true);
        });
        n.put("fileMove", (sc, l) -> {
            Path a = resolve(str(l, 1)), b = resolve(str(l, 2));
            try {
                Files.createDirectories(b.getParent());
                Files.move(a, b, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) { throw fail("move " + str(l, 1), e); }
            return NONE;
        });
    }
}
