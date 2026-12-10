package com.wiyuka.multiserver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.Locale;
import com.wiyuka.multiserver.recording.RecordingMode;
import net.fabricmc.loader.api.FabricLoader;

public final class MultiServerConfig {
    public static final int DEFAULT = 4, MIN = 1, MAX = 64;

    private MultiServerConfig() {}

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("multiserver.properties");
    }

    public static boolean valid(int limit) {
        return limit >= MIN && limit <= MAX;
    }

    public static int loadMaxSessions(Path file) {
        try {
            Files.createDirectories(file.getParent());
            if (Files.notExists(file)) {
                try (var defaults = MultiServerConfig.class.getResourceAsStream("/multiserver-defaults.properties")) {
                    if (defaults == null) throw new IOException("Missing default config");
                    Files.copy(defaults, file);
                } catch (FileAlreadyExistsException ignored) {
                    // Another instance using this config directory created it first.
                }
            }
            Properties config = new Properties();
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                config.load(reader);
            }
            int limit = Integer.parseInt(config.getProperty("maxSessions", "").trim());
            if (!valid(limit)) throw new IllegalArgumentException("expected " + MIN + ".." + MAX);
            return limit;
        } catch (IOException | IllegalArgumentException ex) {
            MultiServerClient.LOGGER.warn("Cannot read maxSessions from {} ({}); using {}", file, ex.getMessage(), DEFAULT);
            return DEFAULT;
        }
    }

    public static void saveMaxSessions(Path file, int limit) throws IOException {
        save(file, limit, null);
    }

    public static RecordingMode loadRecordingMode(Path file) {
        Properties config = new Properties();
        if (Files.notExists(file)) return RecordingMode.ALL;
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            config.load(reader);
            return RecordingMode.valueOf(config.getProperty("recordingMode", "all").strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | IOException ex) {
            MultiServerClient.LOGGER.warn("Invalid recording configuration in {}; recording disabled until corrected", file);
            return RecordingMode.OFF;
        }
    }

    public static void save(Path file, int limit, RecordingMode mode) throws IOException {
        if (!valid(limit)) throw new IllegalArgumentException("Invalid session limit");
        Files.createDirectories(file.getParent());
        Properties config = new Properties();
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                config.load(reader); // preserve any other settings
            } catch (IllegalArgumentException malformed) {
                throw new IOException("Malformed properties file", malformed);
            }
        }
        config.setProperty("maxSessions", Integer.toString(limit));
        if (mode != null) config.setProperty("recordingMode", mode.id());
        Path temporary = Files.createTempFile(file.getParent(), "multiserver-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                config.store(writer, "MultiServer: simultaneous sessions including singleplayer (1-64)");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
