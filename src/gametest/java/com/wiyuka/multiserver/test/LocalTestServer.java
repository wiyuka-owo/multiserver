package com.wiyuka.multiserver.test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

final class LocalTestServer implements AutoCloseable {
    final int port;
    private final int rconPort;
    private final String password = UUID.randomUUID().toString();
    private final Process process;
    private final Path log;

    LocalTestServer(Path root, String name) throws IOException {
        this(root, name, null);
    }

    LocalTestServer(Path root, String name, TestResourcePacks.Pack pack) throws IOException {
        this(root, name, pack, Map.of());
    }

    LocalTestServer(Path root, String name, TestResourcePacks.Pack pack, Map<String, String> settings) throws IOException {
        port = freePort();
        rconPort = freePort();
        Path directory = Files.createDirectories(root.resolve(name));
        log = directory.resolve("server-console.log");
        Properties properties = new Properties();
        properties.setProperty("server-ip", "127.0.0.1");
        properties.setProperty("server-port", Integer.toString(port));
        properties.setProperty("enable-rcon", "true");
        properties.setProperty("rcon.port", Integer.toString(rconPort));
        properties.setProperty("rcon.password", password);
        properties.setProperty("online-mode", "false");
        properties.setProperty("enforce-secure-profile", "false");
        properties.setProperty("enable-status", "true");
        properties.setProperty("max-players", "2");
        properties.setProperty("gamemode", "creative");
        properties.setProperty("difficulty", "peaceful");
        properties.setProperty("allow-flight", "true");
        properties.setProperty("view-distance", "3");
        properties.setProperty("simulation-distance", "3");
        properties.setProperty("spawn-protection", "0");
        properties.setProperty("level-seed", "1");
        properties.setProperty("level-type", "minecraft:flat");
        properties.setProperty("generate-structures", "false");
        if (pack != null) {
            properties.setProperty("resource-pack", pack.url());
            properties.setProperty("resource-pack-sha1", pack.hash());
            properties.setProperty("resource-pack-id", pack.id().toString());
            properties.setProperty("require-resource-pack", "true");
        }
        properties.setProperty("generator-settings", "{\"biome\":\"minecraft:plains\",\"layers\":[{\"block\":\"minecraft:bedrock\",\"height\":1},{\"block\":\"minecraft:dirt\",\"height\":2},{\"block\":\"minecraft:grass_block\",\"height\":1}]}");
        properties.putAll(settings);
        try (OutputStream out = Files.newOutputStream(directory.resolve("server.properties"))) {
            properties.store(out, "Isolated MultiServer integration server, bound to localhost");
        }
        Files.writeString(directory.resolve("eula.txt"), "eula=true\n");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        process = new ProcessBuilder(java, "-Xms256M", "-Xmx768M", "-jar",
                System.getProperty("multiserver.test.serverJar"), "nogui")
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    }

    boolean ready() {
        try {
            String output = consoleOutput();
            if (!process.isAlive()) throw new AssertionError("Test server exited: " + output);
            return output.contains("RCON running on");
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    String command(String command) {
        try (Socket socket = new Socket("127.0.0.1", rconPort)) {
            socket.setSoTimeout(10_000);
            send(socket, 1, 3, password);
            Response auth = receive(socket);
            if (auth.id != 1) throw new IOException("RCON authentication failed");
            send(socket, 2, 2, command);
            return receive(socket).text;
        } catch (IOException exception) {
            throw new AssertionError("Test server command failed: " + command, exception);
        }
    }

    long loginCount() throws IOException {
        return consoleOutput().lines().filter(line -> line.contains("logged in with entity id")).count();
    }

    private String consoleOutput() throws IOException {
        // The child JVM may emit localized diagnostics, or still be writing a multibyte character.
        // We only match ASCII server markers; do not fail the test on a malformed log byte.
        return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
    }

    private static void send(Socket socket, int id, int type, String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer = ByteBuffer.allocate(data.length + 14).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(data.length + 10).putInt(id).putInt(type).put(data).put((byte) 0).put((byte) 0);
        socket.getOutputStream().write(buffer.array());
    }

    private static Response receive(Socket socket) throws IOException {
        byte[] header = socket.getInputStream().readNBytes(4);
        if (header.length != 4) throw new IOException("Truncated RCON header");
        int length = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (length < 10 || length > 1_048_576) throw new IOException("Invalid RCON length");
        byte[] body = socket.getInputStream().readNBytes(length);
        if (body.length != length) throw new IOException("Truncated RCON response");
        int id = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt();
        return new Response(id, new String(body, 8, length - 10, StandardCharsets.UTF_8));
    }

    private record Response(int id, String text) {}

    static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
    }

    @Override
    public void close() {
        if (!process.isAlive()) return;
        try {
            process.getOutputStream().write("stop\n".getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().flush();
            if (!process.waitFor(20, TimeUnit.SECONDS)) process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly();
        } catch (IOException | InterruptedException exception) {
            process.destroyForcibly();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }
}
