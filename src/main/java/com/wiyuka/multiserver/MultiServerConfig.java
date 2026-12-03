package com.wiyuka.multiserver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class MultiServerConfig {
    private static final int DEFAULT = 4;
    private static final int MAX = 64;

    private MultiServerConfig() {}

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
            if (limit < 1 || limit > MAX) throw new IllegalArgumentException("expected 1.." + MAX);
            return limit;
        } catch (IOException | IllegalArgumentException ex) {
            MultiServerClient.LOGGER.warn("Cannot read maxSessions from {} ({}); using {}", file, ex.getMessage(), DEFAULT);
            return DEFAULT;
        }
    }
}
