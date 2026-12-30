package dev.luancher.mod;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The game directory is trusted, even on a relocated drive. Check scripts and every child before use. */
final class ScriptFiles {
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9\u00b9\u00b2\u00b3]|lpt[1-9\u00b9\u00b2\u00b3]) *(?:\\..*)?");
    private final Path root;

    ScriptFiles(Path scripts) { root = scripts.toAbsolutePath().normalize(); }

    record Entry(String rel, boolean directory) {
        String name() { return rel.substring(rel.lastIndexOf('/') + 1); }
    }

    private static IOException unsafe(Path path) {
        return new IOException("Unsafe script path or link: " + path.getFileName());
    }

    // OneDrive placeholders can be reported as isOther(). Allow cloud data, never a junction or symlink.
    static boolean cloud(int tag) {
        return (tag & 0xffff0fff) == 0x9000001a || tag == 0x80000021;
    }

    private static void verifyWindows(Path path, BasicFileAttributes attrs) throws IOException {
        var kernel = Kernel32.INSTANCE;
        int sharing = WinNT.FILE_SHARE_READ | WinNT.FILE_SHARE_WRITE | WinNT.FILE_SHARE_DELETE;
        var handle = kernel.CreateFile(path.toString(), 0, sharing, null, WinNT.OPEN_EXISTING,
            WinNT.FILE_FLAG_OPEN_REPARSE_POINT | WinNT.FILE_FLAG_BACKUP_SEMANTICS, null);
        if (WinBase.INVALID_HANDLE_VALUE.equals(handle)) throw unsafe(path);
        try {
            if (attrs.isOther()) {
                var tag = new WinBase.FILE_ATTRIBUTE_TAG_INFO();
                if (!kernel.GetFileInformationByHandleEx(handle, WinBase.FileAttributeTagInfo, tag.getPointer(),
                        new WinDef.DWORD(tag.size()))) throw unsafe(path);
                tag.read();
                if (!cloud(tag.ReparseTag)) throw unsafe(path);
            }
            if (!attrs.isDirectory()) {
                var info = new WinBase.FILE_STANDARD_INFO();
                if (!kernel.GetFileInformationByHandleEx(handle, WinBase.FileStandardInfo, info.getPointer(),
                        new WinDef.DWORD(info.size()))) throw unsafe(path);
                info.read();
                if (info.NumberOfLinks != 1) throw unsafe(path);
            }
        } finally { kernel.CloseHandle(handle); }
    }

    private static BasicFileAttributes inspect(Path path, Path physical) throws IOException {
        BasicFileAttributes attrs;
        try { attrs = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS); }
        catch (NoSuchFileException e) { return null; }
        if (attrs.isSymbolicLink()) throw unsafe(path);
        if (java.io.File.separatorChar == '\\') {
            if (!attrs.isDirectory() || attrs.isOther()) verifyWindows(path, attrs);
        } else if (!attrs.isDirectory()) {
            if (!attrs.isRegularFile() || path.getFileSystem().supportedFileAttributeViews().contains("unix")
                    && ((Number) Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS)).longValue() != 1)
                throw unsafe(path);
        }
        if (!path.toRealPath().equals(physical)) throw unsafe(path);
        return attrs;
    }

    private static void validate(String part) throws IOException {
        if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || part.contains(":") ||
                part.contains("\\") || DEVICE.matcher(part).matches())
            throw new IOException("Invalid script path component: " + part);
    }

    Path resolve(String rel) throws IOException {
        String name = rel.replace('\\', '/');
        if (!name.isEmpty()) for (String part : name.split("/", -1)) validate(part);
        Path path = root.resolve(name);
        if (!path.startsWith(root)) throw unsafe(path);
        Path current = root.getParent();
        Path physical = current.toRealPath();
        for (Path part : current.relativize(path)) {
            current = current.resolve(part);
            physical = physical.resolve(part);
            var attrs = inspect(current, physical);
            if (attrs == null) break;
            if ((!current.equals(path) || current.equals(root)) && !attrs.isDirectory()) throw unsafe(current);
        }
        return path;
    }

    Path child(String name) throws IOException {
        if (name.isEmpty()) throw new IOException("Expected a path below scripts");
        return resolve(name);
    }

    void mkdir(String name) throws IOException {
        Files.createDirectories(resolve(name));
        resolve(name);
    }

    static String read(Path path) throws IOException {
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(in.readAllBytes())).toString();
        }
    }

    String readIfPresent(String name) throws IOException {
        Path path = child(name);
        return Files.notExists(path, NOFOLLOW_LINKS) ? null : read(path);
    }

    void write(String name, String content, boolean createOnly) throws IOException {
        Files.createDirectories(child(name).getParent());
        Files.writeString(child(name), content, StandardCharsets.UTF_8, NOFOLLOW_LINKS, StandardOpenOption.WRITE,
            createOnly ? StandardOpenOption.CREATE_NEW : StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
    }

    // The browser skips unsafe entries. A recursive copy or move must reject the whole tree before creating anything.
    List<Entry> scan(String folder, int depth, boolean strict) throws IOException {
        record Pending(String rel, int depth) {}
        List<Entry> entries = new ArrayList<>();
        var pending = new ArrayDeque<Pending>();
        pending.add(new Pending(folder, depth));
        while (!pending.isEmpty()) {
            var next = pending.removeFirst();
            Path dir = resolve(next.rel());
            Path physical = dir.toRealPath();
            try (var children = Files.newDirectoryStream(dir)) {
                for (Path path : children) {
                    String part = path.getFileName().toString();
                    if (!strict && part.startsWith(".")) continue;
                    try {
                        validate(part);
                        var attrs = inspect(path, physical.resolve(part));
                        if (attrs == null) continue;
                        String rel = next.rel().isEmpty() ? part : next.rel() + "/" + part;
                        entries.add(new Entry(rel, attrs.isDirectory()));
                        if (attrs.isDirectory() && next.depth() > 1) pending.add(new Pending(rel, next.depth() - 1));
                    } catch (IOException e) {
                        if (strict) throw e;
                    }
                }
            }
        }
        return entries;
    }

    private void copyFile(String from, String to) throws IOException {
        try (var in = Files.newInputStream(child(from), NOFOLLOW_LINKS)) { Files.copy(in, child(to)); }
    }

    void copy(String from, String to) throws IOException {
        Path src = child(from), dst = child(to);
        if (dst.startsWith(src)) throw new IOException("Cannot copy a folder into itself");
        if (!Files.isDirectory(src, NOFOLLOW_LINKS)) { copyFile(from, to); return; }
        var entries = scan(from, Integer.MAX_VALUE, true);
        Files.createDirectory(child(to));
        for (var entry : entries) {
            String target = to + entry.rel().substring(from.length());
            if (entry.directory()) Files.createDirectory(child(target));
            else copyFile(entry.rel(), target);
        }
    }

    private Path editable(String name) throws IOException {
        Path path = child(name);
        if (ScriptManager.isSystemFolder(name)) throw new IOException("Cannot move or delete system folder: " + name);
        return path;
    }

    void move(String from, String to) throws IOException {
        Path src = editable(from), dst = child(to);
        if (src.equals(dst)) return;
        if (Files.exists(dst, NOFOLLOW_LINKS)) throw new IOException("Already exists: " + to);
        if (Files.isDirectory(src, NOFOLLOW_LINKS)) {
            if (dst.startsWith(src)) throw new IOException("Cannot move a folder into itself");
            scan(from, Integer.MAX_VALUE, true);
        }
        Files.createDirectories(dst.getParent());
        Files.move(editable(from), child(to));
    }

    void delete(String name) throws IOException { Files.delete(editable(name)); }
}
