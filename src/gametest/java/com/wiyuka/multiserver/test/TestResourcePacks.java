package com.wiyuka.multiserver.test;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import net.minecraft.SharedConstants;
import net.minecraft.resource.ResourceType;

final class TestResourcePacks implements AutoCloseable {
    private final HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    final Pack a;
    final Pack b;
    final Pack c;
    final Pack overlay;
    final Pack brokenTexture;

    TestResourcePacks() throws Exception {
        UUID sharedId = UUID.randomUUID();
        a = add("A", sharedId);
        b = add("B", sharedId);
        c = add("C", UUID.randomUUID());
        overlay = add("A-updated", UUID.randomUUID());
        brokenTexture = add("Broken", UUID.randomUUID());
        http.start();
    }

    private Pack add(String marker, UUID id) throws Exception {
        var version = SharedConstants.getGameVersion().packVersion(ResourceType.CLIENT_RESOURCES);
        String format = "[" + version.major() + "," + version.minor() + "]";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            entry(zip, "pack.mcmeta", "{\"pack\":{\"description\":\"MultiServer test " + marker
                    + "\",\"min_format\":" + format + ",\"max_format\":" + format + "}}");
            entry(zip, "assets/multiserver/test/marker.txt", marker);
            if (marker.equals("A")) {
                // A server pack overriding this shader changes ImmediatelyFast's runtime atlas mode.
                // Read the vanilla asset at test time rather than redistributing Minecraft's shader.
                String shader = "assets/minecraft/shaders/core/rendertype_text.vsh";
                try (var vanilla = TestResourcePacks.class.getResourceAsStream("/" + shader)) {
                    if (vanilla == null) throw new IOException("Missing vanilla shader fixture: " + shader);
                    zip.putNextEntry(new ZipEntry(shader));
                    vanilla.transferTo(zip);
                    zip.closeEntry();
                }
            }
            if (marker.equals("Broken")) {
                entry(zip, "assets/multiserver/textures/reload_failure.png", "not a PNG");
            }
            int variant = switch (marker) { case "A", "A-updated" -> 0; case "B" -> 1; default -> 2; };
            entry(zip, "assets/multiserver/font/test.json", "{\"providers\":[{\"type\":\"space\",\"advances\":{\"X\":" + (7 + variant * 5) + "}}]}");
            entry(zip, "assets/multiserver/lang/en_us.json", "{\"multiserver.test.variant\":\"" + marker + "\"}");
            entry(zip, "assets/multiserver/sounds.json", "{\"test_sound\":{\"subtitle\":\"" + marker
                    + "\",\"sounds\":[\"minecraft:note/harp\"]}}");
            BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            int color = new int[] {0xffea4343, 0xff3388f0, 0xff40c86a}[variant];
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, color);
            zip.putNextEntry(new ZipEntry("assets/minecraft/textures/block/stone.png"));
            ImageIO.write(image, "png", zip);
            zip.closeEntry();
            entry(zip, "assets/minecraft/models/block/stone.json", "{\"parent\":\"minecraft:block/cube_all\",\"textures\":{\"all\":\"minecraft:block/stone\"}}");
        }
        byte[] bytes = output.toByteArray();
        String route = "/" + marker + ".zip";
        http.createContext(route, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/zip");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) { body.write(bytes); }
        });
        return new Pack(id, "http://127.0.0.1:" + http.getAddress().getPort() + route,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)));
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @Override
    public void close() { http.stop(0); }

    record Pack(UUID id, String url, String hash) {}
}
