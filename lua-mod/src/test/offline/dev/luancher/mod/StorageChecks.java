package dev.luancher.mod;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Deterministic workspace size and shared inbox tests. No Fabric instance or wall-clock sleeps. */
final class StorageChecks {
    private static final int LIMIT = 16 * 1024 * 1024;

    static void run() throws Exception {
        Path dir = Files.createTempDirectory(Path.of("."), "storage-");
        Path file = dir.resolve("text.txt");
        long sent = System.currentTimeMillis();
        Path message = dir.resolve(sent + "-" + Swarm.ME + "-a.msg");
        Path future = dir.resolve(Long.MAX_VALUE + "-invalid.msg");
        try {
            FilesApi.write(file, "keep", false);
            reject(file, "\u00a2".repeat(LIMIT / 2 + 1), false);
            check(Files.readString(file).equals("keep"), "oversize overwrite truncated the file");
            try (var f = new RandomAccessFile(file.toFile(), "rw")) { f.setLength(LIMIT - 4); }
            reject(file, "\u20ac\u00a2", true);
            check(Files.size(file) == LIMIT - 4, "failed append wrote data");
            FilesApi.write(file, "\ud83d\ude00", true);
            check(Files.size(file) == LIMIT, "exact size with four-byte character");
            reject(file, "a", true);
            FilesApi.write(file, "new", false);
            FilesApi.write(file, "\u20ac", true);
            check(Files.readString(file).equals("new\u20ac"), "overwrite and append");
            Files.delete(file);
            FilesApi.write(file, "new", true);
            check(Files.size(file) == 3, "append creates a file");

            Files.createFile(message);
            Files.createFile(future);
            var field = Swarm.class.getDeclaredField("SEEN");
            field.setAccessible(true);
            Map<?, ?> seen = (Map<?, ?>) field.get(null);
            Swarm.poll(dir, sent);
            Swarm.poll(dir, sent + 30_000);
            check(seen.size() == 1 && seen.containsKey(message.getFileName().toString()), "expiry boundary and future timestamp");
            Files.delete(message); // A second instance wins the race to delete the message.
            Swarm.poll(dir.resolve("missing"), sent + 30_001);
            check(seen.isEmpty(), "shared directory disappeared");
            Files.createFile(message);
            Swarm.poll(dir, sent + 30_001);
            check(!Files.exists(message) && seen.isEmpty(), "expired file still in the inbox");
        } finally {
            Files.deleteIfExists(future);
            Files.deleteIfExists(message);
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
        System.out.println("Storage checks passed: UTF-8 overwrite, append, shared inbox expiry");
    }

    private static void reject(Path path, String text, boolean append) throws Exception {
        try { FilesApi.write(path, text, append); }
        catch (IllegalArgumentException ex) {
            check(ex.getMessage().contains("16 MiB"), "missing size explanation");
            return;
        }
        throw new AssertionError("Oversized write succeeded");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
