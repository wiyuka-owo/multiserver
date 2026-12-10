package com.wiyuka.multiserver.test;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.session.ServerSession;
import com.wiyuka.multiserver.ui.SessionScreen;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.minecraft.client.font.Font;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.packet.s2c.common.ResourcePackSendS2CPacket;
import net.minecraft.network.packet.s2c.common.ResourcePackRemoveS2CPacket;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.block.Blocks;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class SessionFeaturesTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(client -> MultiServerClient.manager().animation().setStyle(com.wiyuka.multiserver.ui.SwitchAnimation.Style.FADE));
        Path root = Path.of(System.getProperty("multiserver.test.root"), "features-" + System.currentTimeMillis());
        try (TestResourcePacks packs = new TestResourcePacks();
             LocalTestServer a = new LocalTestServer(root, "server-a", packs.a);
             LocalTestServer b = new LocalTestServer(root, "server-b", packs.b);
             LocalTestServer c = new LocalTestServer(root, "server-c", packs.c);
             LocalTestServer d = new LocalTestServer(root, "server-d")) {
            context.waitFor(client -> a.ready() && b.ready() && c.ready() && d.ready(), 16_000);
            Optional<Boolean> baseAtlasMode = context.computeOnClient(client -> immediatelyFastAtlasMode());
            var firstPresentation = PackPresentationProbe.count(context);
            ServerSession first = connect(context, "Test A", a.port);
            waitPack(context, "A");
            PackPresentationProbe.expectSplashes(context, firstPresentation, 1, "Initial server join applies and acknowledges its required pack with the vanilla loading screen");
            ServerSession second = connect(context, "Test B", b.port);
            waitPack(context, "B");
            check(first.isOpen(), "Required packs with the same UUID remain isolated across servers");

            context.runOnClient(client -> MultiServerClient.manager().applyPacket(first.state.player.networkHandler,
                    () -> first.state.player.networkHandler.onResourcePackSend(new ResourcePackSendS2CPacket(
                            packs.overlay.id(), packs.overlay.url(), packs.overlay.hash(), false, Optional.empty()))));
            context.waitFor(client -> first.resourcePacks.packs().size() == 2 && first.resourcePacks.pending() == null, 800);
            context.runOnClient(client -> check("B".equals(marker(client)), "Background pack updates leave the visible resources unchanged"));
            switchTo(context, first, -1);
            waitPack(context, "A-updated");
            switchTo(context, second, 1);
            waitPack(context, "B");
            context.runOnClient(client -> MultiServerClient.manager().applyPacket(first.state.player.networkHandler,
                    () -> first.state.player.networkHandler.onResourcePackRemove(new ResourcePackRemoveS2CPacket(Optional.of(packs.overlay.id())))));
            context.waitFor(client -> first.resourcePacks.packs().size() == 1 && first.resourcePacks.pending() == null, 2000);

            // 只监听不响应，让客户端停在登录界面，等待点击取消
            try (ServerSocket pendingServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                beginConnect(context, "Pending login", pendingServer.getLocalPort(), ServerInfo.ResourcePackPolicy.ENABLED);
                context.waitFor(client -> MultiServerClient.manager().selected().connection != null, 2000);
                ServerSession attempt = context.computeOnClient(client -> MultiServerClient.manager().selected());
                a.command("gamemode survival @a");
                a.command("item replace entity @a weapon.mainhand with minecraft:totem_of_undying");
                a.command("damage @a 100 minecraft:generic");
                context.waitTicks(40);
                context.runOnClient(client -> check(first.connection.isOpen(),
                        "Background totem particles do not disconnect a server while a new connection is loading"));
                press(context, ScreenTexts.CANCEL);
                context.waitFor(client -> MultiServerClient.manager().selected() == second, 2000);
                context.runOnClient(client -> attempt.connection.getPacketListener().onDisconnected(new DisconnectionInfo(Text.literal("Late cancelled login"))));
                context.waitTicks(10);
                context.runOnClient(client -> check(client.player == second.state.player && first.isOpen() && second.isOpen(),
                        "Cancelling login and a delayed callback preserve both established connections"));
            }
            waitPack(context, "B");

            beginConnect(context, "Cancelled configuration", c.port, ServerInfo.ResourcePackPolicy.PROMPT);
            context.waitFor(client -> client.currentScreen instanceof ConfirmScreen, 4000);
            ServerSession configuring = context.computeOnClient(client -> MultiServerClient.manager().selected());
            press(context, ScreenTexts.DISCONNECT);
            context.waitFor(client -> MultiServerClient.manager().selected() == second, 3000);
            context.runOnClient(client -> configuring.connection.getPacketListener().onDisconnected(new DisconnectionInfo(Text.literal("Late cancelled configuration"))));
            context.waitTicks(10);
            context.runOnClient(client -> check(client.player == second.state.player && first.isOpen() && second.isOpen(),
                    "Declining a required pack cancels only its connection, including delayed callbacks"));
            waitPack(context, "B");

            ServerSession third = connect(context, "Test C", c.port);
            waitPack(context, "C");
            ServerSession fourth = connect(context, "Test D", d.port);
            waitPack(context, "");
            List<ServerSession> sessions = List.of(first, second, third, fourth);
            context.waitTicks(25);
            context.runOnClient(client -> {
                client.getToastManager().clear();
                MultiServerClient.manager().openScreen();
                long buttons = client.currentScreen.children().stream().filter(child -> child instanceof ButtonWidget).count();
                check(buttons == 10, "All four slots, the effect selector and their controls are present");
                for (var child : client.currentScreen.children()) {
                    if (child instanceof ButtonWidget button) check(button.getY() + button.getHeight() <= client.currentScreen.height,
                            "Session controls fit the game window");
                }
            });
            context.takeScreenshot("four-sessions");
            context.setScreen(() -> null);
            beginConnect(context, "Fifth connection", LocalTestServer.freePort(), ServerInfo.ResourcePackPolicy.ENABLED);
            context.runOnClient(client -> check(MultiServerClient.manager().sessions().size() == 4
                    && MultiServerClient.manager().selected() == fourth && fourth.isOpen(), "The fifth connection is refused without disrupting existing sessions"));
            context.setScreen(() -> null);
            String[] markers = {"A", "B", "C", ""};
            Map<String, Object> atlases = new HashMap<>();
            Map<String, Object> models = new HashMap<>();
            Map<String, Object> pipelines = new HashMap<>();
            a.command("execute at @a run fill ~-5 ~-1 ~-5 ~5 ~-1 ~5 minecraft:stone");
            b.command("execute at @a run fill ~-5 ~-1 ~-5 ~5 ~-1 ~5 minecraft:stone");
            a.command("execute as @a at @s run tp @s ~ ~ ~ 0 60");
            b.command("execute as @a at @s run tp @s ~ ~ ~ 0 60");
            for (int direction : new int[] {1, -1}) {
                if (direction == -1) {
                    context.runOnClient(client -> {
                        var cache = MultiServerClient.manager().resourcePacks().cache();
                        int banks = cache.size();
                        check(banks >= 3, "All three inactive pack stacks were retained");
                        // Mirrors the ordinary refresh used by ImmediatelyFast (GameOptions unchanged).
                        client.fontManager.setActiveFilters(client.options);
                        client.fontManager.setActiveFilters(client.options);
                        check(cache.size() == banks, "Repeated equal font filters do not evict warmed banks");
                    });
                }
                long reloads = context.computeOnClient(client -> MultiServerClient.manager().resourcePacks().cache().reloadCount());
                for (int step = 1; step <= 4; step++) {
                    int index = Math.floorMod(3 + direction * step, 4);
                    switchTo(context, sessions.get(index), direction);
                    waitPack(context, markers[index]);
                    String expected = markers[index];
                    context.runOnClient(client -> {
                        baseAtlasMode.ifPresent(base -> check(immediatelyFastAtlasMode().orElseThrow()
                                == (base && !expected.equals("A")), "ImmediatelyFast atlas mode follows pack: " + expected));
                        Object atlas = client.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE).getGlTexture();
                        Object model = client.getBlockRenderManager().getModel(Blocks.STONE.getDefaultState());
                        Object pipeline = RenderSystem.getDevice().precompilePipeline(RenderPipelines.SOLID_BLOCK, null);
                        if (direction == 1) { atlases.put(expected, atlas); models.put(expected, model); pipelines.put(expected, pipeline); }
                        else {
                            check(atlas == atlases.get(expected), "Switching reuses the original GPU atlas: " + expected);
                            check(model == models.get(expected), "Switching reuses the original baked block model: " + expected);
                            check(pipeline == pipelines.get(expected), "Switching reuses the compiled GPU shader pipeline: " + expected);
                        }
                        if (!expected.isEmpty()) {
                            int width = client.textRenderer.getWidth(Text.literal("X").styled(style -> style.withFont(
                                    new StyleSpriteSource.Font(Identifier.of("multiserver", "test")))));
                            check(width == 7 + index * 5, "Font resources match the selected server: " + expected);
                            check(Text.translatable("multiserver.test.variant").getString().equals(expected), "Translations match the selected server");
                            check(client.getSoundManager().get(Identifier.of("multiserver", "test_sound")).getSubtitle().getString().equals(expected),
                                    "Sound definitions match the selected server");
                        }
                    });
                    if (direction == -1 && index < 2) {
                        context.waitTicks(30);
                        context.takeScreenshot("cached-resources-" + expected);
                    }
                }
                if (direction == -1) context.runOnClient(client -> check(
                        MultiServerClient.manager().resourcePacks().cache().reloadCount() == reloads,
                        "All four warmed servers switch without any resource reload"));
            }
            check(a.loginCount() == 1 && b.loginCount() == 1 && c.loginCount() == 1 && d.loginCount() == 1,
                    "Four-way shortcut switching and resource reloads do not reconnect");
            context.runOnClient(client -> {
                var renderer = MultiServerClient.manager().animation().renderer();
                check(renderer.worldPasses() == 0 && renderer.hudPasses() == 0 && !renderer.hasBuffers(),
                        "Fade switches never render or allocate glitch buffers");
            });
            testGlitch(context, a, b, first, second, sessions);
            AtomicBoolean fontCloseAttempted = new AtomicBoolean();
            context.runOnClient(client -> {
                var manager = MultiServerClient.manager();
                manager.activate(first);
                client.fontManager.fonts.add(0, new Font() {
                    @Override
                    public IntSet getProvidedGlyphs() { return IntSets.EMPTY_SET; }

                    @Override
                    public void close() {
                        fontCloseAttempted.set(true);
                        throw new IllegalStateException("Expected test font close failure");
                    }
                });
                manager.activate(fourth);
            });
            PackPresentationProbe.manual(context);
            context.waitFor(client -> client.getOverlay() == null && MultiServerClient.manager().resourcePacks().cache().size() == 0, 8000);
            check(fontCloseAttempted.get(), "Invalidation attempts to close the failing font provider");
            context.runOnClient(client -> check(((GpuTexture) atlases.get("A")).isClosed(), "Invalidation releases the old cached GPU atlas"));
            switchTo(context, first, 1);
            waitPack(context, "A");
            context.runOnClient(client -> check(client.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE).getGlTexture() != atlases.get("A"),
                    "Manual resource reload invalidates old GPU resources and prepares a fresh bank"));
            for (int i = 1; i < 4; i++) { switchTo(context, sessions.get(i), 1); waitPack(context, markers[i]); }
            for (boolean unicode : new boolean[]{true, false}) {
                context.runOnClient(client -> {
                    var cache = MultiServerClient.manager().resourcePacks().cache();
                    var option = unicode ? client.options.getForceUnicodeFont() : client.options.getJapaneseGlyphVariants();
                    boolean original = option.getValue();
                    check(cache.size() > 0, "Font option invalidation starts with warmed resources");
                    try {
                        option.setValue(!original);
                        check(cache.size() == 0, "Actually changing " + (unicode ? "Unicode" : "Japanese glyphs") + " evicts inactive banks");
                    } finally {
                        option.setValue(original);
                    }
                });
                switchTo(context, first, 1);
                waitPack(context, "A");
                switchTo(context, fourth, -1);
                waitPack(context, "");
            }
            testBrokenTexture(context, fourth, sessions, packs.brokenTexture);
            long deadline = System.nanoTime() + 25_000_000_000L;
            while (System.nanoTime() < deadline) { context.waitTicks(5); Thread.sleep(20); }
            for (var server : List.of(a, b, c, d)) check(server.command("list").contains("1 of a max"), "Every server survives keepalive checks");
            context.runOnClient(client -> MultiServerClient.manager().disconnect(second));
            switchTo(context, third, -1);
            waitPack(context, "C");
            context.runOnClient(client -> MultiServerClient.manager().disconnect(third));
            context.waitFor(client -> MultiServerClient.manager().selected() == first, 2000);
            waitPack(context, "A");
            context.runOnClient(client -> {
                MultiServerClient.manager().disconnect(fourth);
                MultiServerClient.manager().disconnect(first);
            });
            waitPack(context, "");
            context.waitFor(client -> MultiServerClient.manager().resourcePacks().cache().size() == 0, 200);
            context.setScreen(TitleScreen::new);
            Files.writeString(root.resolve("PASS.txt"), "PASS: four sessions, both shortcut directions and wraparound, fifth connection limit, required packs with overlapping UUIDs, background pack push/pop, zero-reload cached switching with original GPU atlases and shader pipelines, baked models, per-bank fonts/translations/sounds, repeated equal font filters retain banks, changed Unicode/Japanese options invalidate banks, ImmediatelyFast runtime atlas fixture: " + baseAtlasMode + ", F3+T invalidation and GPU disposal despite a failing font, corrupt texture reload failure and resource fallback, login/configuration cancellation and delayed callbacks, four-session keepalive, disconnect recovery, final cache disposal.\n");
            MultiServerClient.LOGGER.info("MULTISERVER FEATURES PASSED: {}", root);
        } catch (Exception exception) {
            throw new AssertionError("Session features failed; logs: " + root, exception);
        }
    }

    /** Query the real optional mod, independent of the production bridge. */
    private static Optional<Boolean> immediatelyFastAtlasMode() {
        if (!FabricLoader.getInstance().isModLoaded("immediatelyfast")) return Optional.empty();
        try {
            Object runtime = Class.forName("net.raphimc.immediatelyfast.ImmediatelyFast").getField("runtimeConfig").get(null);
            return Optional.of(runtime.getClass().getField("font_atlas_resizing").getBoolean(runtime));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not observe ImmediatelyFast's runtime font atlas mode", e);
        }
    }

    private static void testBrokenTexture(ClientGameTestContext context, ServerSession session,
                                          List<ServerSession> sessions, TestResourcePacks.Pack pack) {
        var presentations = PackPresentationProbe.count(context);
        Identifier texture = Identifier.of("multiserver", "textures/reload_failure.png");
        GpuTexture previousAtlas = context.computeOnClient(client ->
                client.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE).getGlTexture());
        long reloads = context.computeOnClient(client -> {
            client.getTextureManager().getTexture(texture);
            return MultiServerClient.manager().resourcePacks().cache().reloadCount();
        });
        context.runOnClient(client -> MultiServerClient.manager().applyPacket(session.state.player.networkHandler,
                () -> session.state.player.networkHandler.onResourcePackSend(new ResourcePackSendS2CPacket(
                        pack.id(), pack.url(), pack.hash(), false, Optional.empty()))));
        context.waitFor(client -> MultiServerClient.manager().resourcePacks().cache().reloadCount() > reloads
                && session.resourcePacks.pending() == null
                && !MultiServerClient.manager().resourcePacks().cache().isPreparing()
                && client.getOverlay() == null, 4000);
        PackPresentationProbe.expectSplashes(context, presentations, 2, "Corrupt server pack and its forced fallback both use the vanilla loading screen");
        context.runOnClient(client -> {
            check(session.resourcePacks.packs().isEmpty() && marker(client).isEmpty(),
                    "A corrupt texture fails the resource reload and restores the previous pack stack");
            check(MultiServerClient.manager().selected() == session && client.player == session.state.player,
                    "Resource reload failure preserves the selected session");
            check(previousAtlas.isClosed(), "Successful fallback releases the superseded resource bank");
            for (var connected : sessions) check(connected.isOpen(), "Resource reload failure preserves all four connections");
            client.getTextureManager().destroyTexture(texture);
        });
    }

    static void beginConnect(ClientGameTestContext context, String name, int port, ServerInfo.ResourcePackPolicy policy) {
        context.runOnClient(client -> {
            ServerInfo info = new ServerInfo(name, "127.0.0.1:" + port, ServerInfo.ServerType.OTHER);
            info.setResourcePackPolicy(policy);
            ConnectScreen.connect(new SessionScreen(MultiServerClient.manager()), client, ServerAddress.parse(info.address), info, false, null);
        });
    }

    private static void testGlitch(ClientGameTestContext context, LocalTestServer a, LocalTestServer b,
                                  ServerSession first, ServerSession second, List<ServerSession> sessions) throws IOException {
        context.runOnClient(client -> {
            MultiServerClient.manager().animation().cancel();
            MultiServerClient.manager().activate(first);
        });
        waitPack(context, "A");
        for (var server : List.of(a, b)) {
            server.command("gamemode creative @a");
            server.command("tp @a 8 -45 -24 0 35");
        }
        a.command("item replace entity @a hotbar.0 with minecraft:diamond 12");
        b.command("item replace entity @a hotbar.0 with minecraft:emerald 24");
        context.waitTicks(20);
        context.runOnClient(client -> {
            for (var session : List.of(first, second)) {
                session.state.player.getAbilities().flying = true;
                session.state.player.sendAbilitiesUpdate();
            }
        });
        a.command("tp @a 8 -45 -24 0 35");
        b.command("tp @a 8 -45 -24 0 35");
        context.waitTicks(30);
        for (var server : List.of(a, b)) {
            server.command("fill -16 -61 -16 31 -61 31 minecraft:stone");
            server.command("fill -8 -60 4 -5 -48 7 minecraft:deepslate_bricks");
            server.command("fill 20 -60 12 23 -51 15 minecraft:quartz_block");
        }
        context.waitTicks(10);
        long reloads = context.computeOnClient(client -> MultiServerClient.manager().resourcePacks().cache().reloadCount());
        long animationStart = System.nanoTime();
        context.runOnClient(client -> {
            client.getToastManager().clear();
            var manager = MultiServerClient.manager();
            manager.animation().cancel();
            manager.animation().setStyle(com.wiyuka.multiserver.ui.SwitchAnimation.Style.GLITCH);
            manager.requestSwitch(second, 1);
            manager.cycle(1);
        });
        context.waitFor(client -> MultiServerClient.manager().animation().seconds() >= 1.2f, 12000);
        context.runOnClient(client -> check(MultiServerClient.manager().selected() == first,
                "Glitch preserves the source until its chunks dissolve"));
        context.takeScreenshot("glitch-outgoing");
        context.waitFor(client -> MultiServerClient.manager().animation().seconds() >= 2.0f, 12000);
        context.takeScreenshot("glitch-hotbar");
        context.waitFor(client -> MultiServerClient.manager().selected() == second, 12000);
        context.takeScreenshot("glitch-empty-midpoint");
        context.waitFor(client -> MultiServerClient.manager().animation().worldProgress() >= 0.35f, 12000);
        context.takeScreenshot("glitch-incoming");
        context.waitFor(client -> !MultiServerClient.manager().animation().isRunning(), 16000);
        context.takeScreenshot("glitch-complete");
        context.runOnClient(client -> {
            var animation = MultiServerClient.manager().animation();
            check(MultiServerClient.manager().selected() == second && client.player == second.state.player,
                    "Repeated shortcuts cannot retarget an active transition");
            check(client.player.getInventory().getStack(0).isOf(net.minecraft.item.Items.EMERALD), "Target hotbar matches the server inventory");
            check(animation.renderer().worldPasses() > 10 && animation.renderer().hudPasses() > 10, "Both real GPU passes rendered");
            MultiServerClient.LOGGER.info("Glitch rendered {} world frames over {} ms", animation.renderer().worldPasses(),
                    (System.nanoTime() - animationStart) / 1_000_000);
            check(!animation.renderer().hasBuffers(), "Transition releases its temporary GPU textures");
            check(MultiServerClient.manager().resourcePacks().cache().reloadCount() == reloads, "Glitch switching does not reload resources");
            for (var session : sessions) check(session.isOpen(), "All four sessions stay connected during glitch");
            MultiServerClient.manager().requestSwitch(first, -1);
        });
        if (System.getProperty("multiserver.test.preview") != null) {
            recordTransition(context);
            context.runOnClient(client -> {
                MultiServerClient.manager().activate(second);
                MultiServerClient.manager().requestSwitch(first, -1);
            });
        }
        context.waitFor(client -> MultiServerClient.manager().animation().seconds() >= 0.5f, 12000);
        int oldWidth = context.computeOnClient(client -> client.getWindow().getWidth());
        int oldHeight = context.computeOnClient(client -> client.getWindow().getHeight());
        context.runOnClient(client -> client.getWindow().setWindowedSize(oldWidth + 80, oldHeight + 40));
        context.waitTicks(5);
        context.runOnClient(client -> {
            check(MultiServerClient.manager().animation().isGlitchActive(), "The transition survives a window resize");
            client.getWindow().setWindowedSize(oldWidth, oldHeight);
        });
        context.runOnClient(client -> MultiServerClient.manager().openScreen());
        long glitchPasses = context.computeOnClient(client -> MultiServerClient.manager().animation().renderer().worldPasses());
        context.runOnClient(client -> {
            check(!MultiServerClient.manager().animation().isRunning() && !MultiServerClient.manager().animation().renderer().hasBuffers(),
                    "Opening F6 aborts the animation and frees GPU resources");
            check(MultiServerClient.manager().selected() == second, "Aborting before the midpoint leaves the source selected");
            client.setScreen(null);
            MultiServerClient.manager().animation().setStyle(com.wiyuka.multiserver.ui.SwitchAnimation.Style.FADE);
            MultiServerClient.manager().requestSwitch(sessions.getLast(), 1);
        });
        context.waitFor(client -> MultiServerClient.manager().selected() == sessions.getLast()
                && !MultiServerClient.manager().animation().isRunning(), 2000);
        waitPack(context, "");
        context.runOnClient(client -> check(MultiServerClient.manager().animation().renderer().worldPasses() == glitchPasses
                        && !MultiServerClient.manager().animation().renderer().hasBuffers(),
                "Fade still completes independently after a cancelled glitch"));
    }

    private static void recordTransition(ClientGameTestContext context) throws IOException {
        Path directory = Files.createDirectories(Path.of(System.getProperty("multiserver.test.preview")));
        var times = new java.util.ArrayList<Long>();
        int frame = 0;
        long deadline = System.nanoTime() + 20_000_000_000L;
        do {
            times.add(System.nanoTime());
            context.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
                    .of(String.format(java.util.Locale.ROOT, "frame-%04d", frame++)).disableCounterPrefix().withDestinationDir(directory));
        } while (System.nanoTime() < deadline && context.computeOnClient(client -> MultiServerClient.manager().animation().isRunning()));
        check(!context.computeOnClient(client -> MultiServerClient.manager().animation().isRunning()), "Recorded transition completes");
        StringBuilder concat = new StringBuilder("ffconcat version 1.0\n");
        for (int i = 0; i < frame; i++) {
            double duration = i + 1 < frame ? (times.get(i + 1) - times.get(i)) / 1_000_000_000.0 : 0.6;
            concat.append(String.format(java.util.Locale.ROOT, "file 'frame-%04d.png'\nduration %.6f\n", i, duration));
        }
        concat.append(String.format(java.util.Locale.ROOT, "file 'frame-%04d.png'\n", frame - 1));
        Files.writeString(directory.resolve("frames.ffconcat"), concat);
    }

    static ServerSession connect(ClientGameTestContext context, String name, int port) {
        beginConnect(context, name, port, ServerInfo.ResourcePackPolicy.ENABLED);
        context.waitFor(client -> client.player != null && client.currentScreen == null && client.getOverlay() == null
                && MultiServerClient.manager().selected().server.name.equals(name), 8000);
        return context.computeOnClient(client -> MultiServerClient.manager().selected());
    }

    private static void switchTo(ClientGameTestContext context, ServerSession target, int direction) {
        context.waitFor(client -> client.getOverlay() == null, 8000);
        context.runOnClient(client -> MultiServerClient.handleKey(client.getWindow().getHandle(), GLFW.GLFW_PRESS,
                new KeyInput(direction < 0 ? GLFW.GLFW_KEY_LEFT : GLFW.GLFW_KEY_RIGHT, 0, GLFW.GLFW_MOD_ALT)));
        context.waitFor(client -> MultiServerClient.manager().selected() == target, 3000);
    }

    static String marker(MinecraftClient client) {
        var resource = client.getResourceManager().getResource(Identifier.of("multiserver", "test/marker.txt"));
        if (resource.isEmpty()) return "";
        try (var input = resource.get().getInputStream()) { return new String(input.readAllBytes(), StandardCharsets.UTF_8); }
        catch (IOException exception) { throw new AssertionError(exception); }
    }

    private static void waitPack(ClientGameTestContext context, String expected) {
        context.waitFor(client -> client.getOverlay() == null && expected.equals(marker(client)), 8000);
    }

    private static void press(ClientGameTestContext context, Text label) {
        context.runOnClient(client -> client.currentScreen.children().stream()
                .filter(child -> child instanceof ButtonWidget button && button.getMessage().getString().equals(label.getString()))
                .map(child -> (ButtonWidget) child).findFirst().orElseThrow().onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0)));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        MultiServerClient.LOGGER.info("PASS: {}", message);
    }
}
