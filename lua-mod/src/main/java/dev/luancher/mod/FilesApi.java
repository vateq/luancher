package dev.luancher.mod;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import party.iroiro.luajava.Lua;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** FileService: files in scripts/workspace (configs, saved data, exports). Nothing outside that folder. */
final class FilesApi {
    private FilesApi() {}

    private static final int MAX = 16 * 1024 * 1024;
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³]) *(?:\\..*)?");

    // Windows marks both junctions and ordinary OneDrive placeholders as isOther().
    // Only the IO_REPARSE_TAG_CLOUD family is a valid placeholder. Never follow a redirect.
    static boolean cloudTag(int tag) {
        return (tag & ~0x0000F000) == 0x9000001A;
    }

    private static boolean unsafe(Path file, BasicFileAttributes attrs) throws IOException {
        if (attrs.isSymbolicLink()) return true;
        if (attrs.isDirectory() && !attrs.isOther()) return false;
        if (java.io.File.separatorChar == '\\') return WindowsLinks.unsafe(file, attrs);
        return !attrs.isRegularFile() || (file.getFileSystem().supportedFileAttributeViews().contains("unix")
            && ((Number) Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS)).longValue() != 1);
    }

    private static final class WindowsLinks {
        static boolean unsafe(Path file, BasicFileAttributes attrs) throws IOException {
            var kernel = Kernel32.INSTANCE;
            int sharing = WinNT.FILE_SHARE_READ | WinNT.FILE_SHARE_WRITE | WinNT.FILE_SHARE_DELETE;
            int flags = WinNT.FILE_FLAG_OPEN_REPARSE_POINT | WinNT.FILE_FLAG_BACKUP_SEMANTICS;
            var handle = kernel.CreateFile(file.toAbsolutePath().toString(), 0, sharing, null,
                WinNT.OPEN_EXISTING, flags, null);
            if (WinBase.INVALID_HANDLE_VALUE.equals(handle))
                throw new IOException("Cannot verify file links: " + file.getFileName());
            try {
                if (attrs.isOther()) {
                    var tag = new WinBase.FILE_ATTRIBUTE_TAG_INFO();
                    if (!kernel.GetFileInformationByHandleEx(handle, WinBase.FileAttributeTagInfo,
                            tag.getPointer(), new WinDef.DWORD(tag.size())))
                        throw new IOException("Cannot verify reparse point: " + file.getFileName());
                    tag.read();
                    if (!cloudTag(tag.ReparseTag)) return true;
                    if (attrs.isDirectory()) return false;
                }
                // NOFOLLOW_LINKS alone cannot distinguish multiple names for a regular file.
                var info = new WinBase.FILE_STANDARD_INFO();
                if (!kernel.GetFileInformationByHandleEx(handle, WinBase.FileStandardInfo,
                        info.getPointer(), new WinDef.DWORD(info.size())))
                    throw new IOException("Cannot verify file links: " + file.getFileName());
                info.read();
                return info.NumberOfLinks != 1;
            } finally { kernel.CloseHandle(handle); }
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        BasicFileAttributes attrs;
        try { attrs = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS); }
        catch (NoSuchFileException missing) { return null; }
        if (unsafe(path, attrs))
            throw new IOException("Links and special files are not allowed: " + path.getFileName());
        return attrs;
    }

    /** The game directory is trusted. Verify scripts, workspace and every existing child before use. */
    static final class Workspace {
        private final Path root;

        Workspace(Path folder) {
            root = folder.toAbsolutePath().normalize();
        }

        Path lexical(String rel) throws IOException {
            String name = rel == null ? "" : rel.replace('\\', '/');
            if (name.startsWith("//") || name.contains(":")) throw outside();
            if (name.startsWith("/")) name = name.substring(1);
            Path path = root.resolve(name).normalize();
            if (!path.startsWith(root)) throw outside();
            for (Path part : root.relativize(path)) {
                String segment = part.toString();
                if (segment.endsWith(".") || segment.endsWith(" ") || DEVICE.matcher(segment).matches()) throw outside();
            }
            return path;
        }

        Path resolve(String rel) throws IOException {
            Path path = lexical(rel);
            Path current = root.getParent().getParent();
            Path physical = current.toRealPath();
            for (Path part : current.relativize(path)) {
                current = current.resolve(part);
                if (attributes(current) == null) break;
                physical = physical.resolve(part);
                if (!current.toRealPath().equals(physical)) throw outside();
            }
            return path;
        }

        private static IOException outside() {
            return new IOException("Expected a relative path inside scripts/workspace");
        }

        String read(String name) throws IOException {
            Path path = resolve(name);
            var attrs = attributes(path);
            if (attrs == null || attrs.isDirectory()) return null;
            if (attrs.size() > MAX)
                throw new IOException("The file is bigger than 16 MiB");
            byte[] data;
            try (var stream = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                data = stream.readNBytes(MAX + 1);
            }
            if (data.length > MAX) throw new IOException("The file is bigger than 16 MiB");
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        }

        void save(String name, String text, boolean append) throws IOException {
            Path path = child(name);
            if (!Files.isDirectory(path.getParent(), NOFOLLOW_LINKS)) {
                Files.createDirectories(path.getParent());
                path = child(name);
            }
            write(path, text, append);
        }

        void mkdir(String name) throws IOException {
            Files.createDirectories(resolve(name));
            resolve(name);
        }

        private Path child(String name) throws IOException {
            Path path = resolve(name);
            if (root.equals(path)) throw new IOException("Cannot replace, move or delete the workspace folder");
            return path;
        }

        // Check before descending (including Windows junctions). Never follow links to obtain sizes.
        private void scan(Path dir, int depth, List<Path> paths, List<Map<String, Object>> rows) throws IOException {
            record Folder(Path path, int remaining) {}
            var pending = new ArrayDeque<Folder>();
            pending.add(new Folder(dir, depth));
            while (!pending.isEmpty()) {
                var parent = pending.removeFirst();
                Path base = resolve(root.relativize(parent.path()).toString()).toRealPath();
                try (var entries = Files.newDirectoryStream(parent.path())) {
                    for (Path path : entries) {
                        BasicFileAttributes attrs;
                        try {
                            attrs = attributes(path);
                            if (attrs == null) continue;
                            if (attrs.isDirectory()) {
                                if (!path.toRealPath().equals(base.resolve(path.getFileName()))) throw outside();
                                if (parent.remaining() > 1) pending.add(new Folder(path, parent.remaining() - 1));
                            }
                        } catch (IOException denied) {
                            // Enumeration may omit an entry. Delete and Move must reject the entire tree.
                            if (rows != null) continue;
                            throw denied;
                        }
                        if (paths != null) paths.add(path);
                        if (rows != null) rows.add(Map.of(
                            "name", path.getFileName().toString(),
                            "path", root.relativize(path).toString().replace('\\', '/'),
                            "folder", attrs.isDirectory(),
                            "size", attrs.isDirectory() ? 0 : (double) attrs.size(),
                            "modified", attrs.lastModifiedTime().toMillis() / 1000.0));
                    }
                }
            }
        }

        List<Map<String, Object>> list(String name, boolean recursive) throws IOException {
            Path dir = resolve(name);
            List<Map<String, Object>> rows = new ArrayList<>();
            if (Files.isDirectory(dir, NOFOLLOW_LINKS)) scan(dir, recursive ? 16 : 1, null, rows);
            rows.sort(Comparator.comparing(row -> (String) row.get("path"), String.CASE_INSENSITIVE_ORDER));
            return rows;
        }

        boolean delete(String name) throws IOException {
            Path path = child(name);
            if (!Files.exists(path, NOFOLLOW_LINKS)) return false;
            var children = new ArrayList<Path>();
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) scan(path, Integer.MAX_VALUE, children, null);
            // Revalidate the parent chain before each deletion as scanning a large tree can take time.
            for (Path p : children.reversed()) Files.delete(child(root.relativize(p).toString()));
            Files.delete(child(name));
            return true;
        }

        void move(String from, String to) throws IOException {
            Path src = child(from), dst = child(to);
            if (!Files.exists(src, NOFOLLOW_LINKS)) throw new NoSuchFileException(from);
            if (Files.isDirectory(src, NOFOLLOW_LINKS)) {
                if (!dst.equals(src) && dst.startsWith(src)) throw outside();
                scan(src, Integer.MAX_VALUE, null, null);
            }
            Files.createDirectories(dst.getParent());
            Files.move(child(from), child(to), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static IllegalStateException fail(String what, IOException e) {
        return new IllegalStateException("FileService: could not " + what + ": " + (e.getMessage() == null ? e : e.getMessage()));
    }

    /** Validate the final UTF-8 byte count before creating, truncating or appending to a file. */
    static void write(Path path, String text, boolean append) throws IOException {
        var attrs = attributes(path);
        long remaining = MAX - (append && attrs != null ? attrs.size() : 0L);
        if (text.length() > remaining) throw tooLarge();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > remaining) throw tooLarge();
        Files.write(path, bytes, NOFOLLOW_LINKS, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
            append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING);
    }

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("FileService: the resulting file would exceed 16 MiB (UTF-8)");
    }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("logoSet", (sc, l) -> { ClientConfig.get().showLogo = l.toBoolean(1); ClientConfig.get().save(); return NONE; });
        n.put("logoGet", (sc, l) -> of(ClientConfig.get().showLogo));
        // themeSet(rgb): the Luancher theme colour in game (menus, logo, Lua UI defaults). themeGet() -> rgb.
        n.put("themeSet", (sc, l) -> { Ui.setAccent((int) l.toNumber(1), true); return NONE; });
        n.put("themeGet", (sc, l) -> of(Ui.ACCENT & 0xFFFFFF));
        n.put("fileRead", operation("read", (w, name, l) -> {
            String text = w.read(name);
            return text == null ? NIL : of(text);
        }));
        n.put("fileWrite", operation("write", (w, name, l) -> { w.save(name, str(l, 2), l.toBoolean(3)); return NONE; }));
        n.put("fileExists", operation("inspect", (w, name, l) -> {
            Path p = w.resolve(name);
            return of(Files.exists(p, NOFOLLOW_LINKS), Files.isDirectory(p, NOFOLLOW_LINKS));
        }));
        n.put("fileList", operation("list", (w, name, l) -> of(w.list(name, l.toBoolean(2)))));
        n.put("fileMkdir", operation("make the folder", (w, name, l) -> { w.mkdir(name); return NONE; }));
        n.put("fileDelete", operation("delete", (w, name, l) -> of(w.delete(name))));
        n.put("fileMove", operation("move", (w, name, l) -> { w.move(name, str(l, 2)); return NONE; }));
    }

    private interface Operation {
        Object[] run(Workspace workspace, String name, Lua lua) throws IOException;
    }

    private static LuaApi.Native operation(String verb, Operation op) {
        return (sc, l) -> {
            String name = l.isNoneOrNil(1) ? "" : str(l, 1);
            try { return op.run(new Workspace(ScriptManager.workspaceDir()), name, l); }
            catch (IOException e) { throw fail(verb + " " + name, e); }
        };
    }
}
