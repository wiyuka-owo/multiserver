package com.wiyuka.multiserver.compat.flashback.io;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.TempFolderProvider;
import com.moulberry.flashback.record.FlashbackMeta;
import com.wiyuka.multiserver.MultiServerClient;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Flashback 0.39.10's ZIP layout, but publish non-destructively. Its native exporter
 * silently skips missing chunks and deletes the source before returning to its caller. */
final class ReplayArchive {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final Map<Path, Object> COMPLETED = new ConcurrentHashMap<>();

    private ReplayArchive() {}

    static Path register(Path spool) {
        Path path = spool.toAbsolutePath().normalize();
        if (!path.getParent().equals(TempFolderProvider.getTypedTempFolder(TempFolderProvider.TempFolderType.RECORDING)
                .toAbsolutePath().normalize()) || !UUID.fromString(path.getFileName().toString()).toString().equals(path.getFileName().toString())) {
            throw new IllegalStateException("Unexpected Flashback recording path: " + path);
        }
        COMPLETED.put(path, new Object());
        return path;
    }

    static Path save(Path path, String label) throws IOException {
        Object lock = lockFor(path);
        synchronized (lock) {
            if (COMPLETED.get(path) != lock) throw new IOException("Recording already handled: " + path);
            String name = label == null || label.isBlank() ? "Session" : label;
            String fileLabel = name.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_").strip();
            fileLabel = fileLabel.substring(0, fileLabel.offsetByCodePoints(0, Math.min(48, fileLabel.codePointCount(0, fileLabel.length()))));
            String stamp = STAMP.format(LocalDateTime.now());
            Path folder = Files.createDirectories(Flashback.getReplayFolder());
            Path target = folder.resolve("MultiServer_" + stamp + "_" + fileLabel + "_" + path.getFileName() + ".zip");
            Path staged = Files.createTempFile(folder, ".multiserver-", ".part");
            try {
                writeAndVerify(path, staged, name + " · " + stamp);
                Files.move(staged, target); // do not overwrite even if the target already exists
            } finally {
                Files.deleteIfExists(staged);
            }
            COMPLETED.remove(path, lock);
            try {
                deleteSpool(path);
            } catch (IOException e) {
                MultiServerClient.LOGGER.warn("Replay saved to {}; could not remove raw files at {}", target, path, e);
            }
            return target;
        }
    }

    static void discard(Path path) throws IOException {
        Object lock = lockFor(path);
        synchronized (lock) {
            if (COMPLETED.get(path) != lock) throw new IOException("Recording already handled: " + path);
            deleteSpool(path);
            COMPLETED.remove(path, lock);
        }
    }

    private static Object lockFor(Path path) throws IOException {
        Object lock = COMPLETED.get(path);
        if (lock == null || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Not a completed MultiServer recording: " + path);
        }
        return lock;
    }

    private static void writeAndVerify(Path spool, Path staged, String name) throws IOException {
        JsonObject json;
        FlashbackMeta meta;
        try (var reader = Files.newBufferedReader(file(spool.resolve("metadata.json")), StandardCharsets.UTF_8)) {
            json = JsonParser.parseReader(reader).getAsJsonObject();
            meta = FlashbackMeta.fromJson(json);
        } catch (RuntimeException e) {
            throw new IOException("Invalid replay metadata in " + spool, e);
        }
        if (meta == null || meta.chunks.isEmpty() || meta.totalTicks <= 0) throw new IOException("Empty replay: " + spool);
        json.addProperty("name", name);
        Map<String, Long> expected = new LinkedHashMap<>();
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(staged)))) {
            zip.setLevel(1);
            byte[] metaBytes = json.toString().getBytes(StandardCharsets.UTF_8);
            zip.putNextEntry(new ZipEntry("metadata.json"));
            zip.write(metaBytes);
            zip.closeEntry();
            expected.put("metadata.json", (long) metaBytes.length);
            for (String chunk : meta.chunks.keySet()) {
                if (!chunk.matches("c[0-9]+\\.flashback")) throw new IOException("Invalid chunk name: " + chunk);
                if (copy(zip, spool.resolve(chunk), chunk, expected) == 0) throw new IOException("Empty replay chunk: " + chunk);
            }
            for (String optional : new String[]{"level_chunk_cache", "icon.png"}) {
                Path path = spool.resolve(optional);
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) copy(zip, path, optional, expected);
            }
            Path caches = spool.resolve("level_chunk_caches");
            if (Files.exists(caches, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(caches, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a cache directory: " + caches);
                try (var entries = Files.newDirectoryStream(caches)) {
                    for (Path entry : entries) copy(zip, entry, "level_chunk_caches/" + entry.getFileName(), expected);
                }
            }
        }
        try (ZipFile saved = new ZipFile(staged.toFile())) {
            if (saved.size() != expected.size()) throw new IOException("Incomplete replay archive: " + spool);
            byte[] buffer = new byte[65536];
            for (var item : expected.entrySet()) {
                ZipEntry entry = saved.getEntry(item.getKey());
                if (entry == null || entry.getSize() != item.getValue()) throw new IOException("Incomplete replay entry: " + item.getKey());
                CRC32 crc = new CRC32();
                try (var in = saved.getInputStream(entry)) {
                    int n;
                    while ((n = in.read(buffer)) != -1) crc.update(buffer, 0, n);
                }
                if (crc.getValue() != entry.getCrc()) throw new IOException("Replay CRC mismatch: " + item.getKey());
            }
        }
    }

    private static long copy(ZipOutputStream zip, Path source, String entry, Map<String, Long> expected) throws IOException {
        long size = Files.size(file(source));
        zip.putNextEntry(new ZipEntry(entry));
        if (Files.copy(source, zip) != size) throw new IOException("Replay file changed during export: " + source);
        zip.closeEntry();
        expected.put(entry, size);
        return size;
    }

    private static Path file(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing replay file: " + path);
        return path;
    }

    private static void deleteSpool(Path path) throws IOException {
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
