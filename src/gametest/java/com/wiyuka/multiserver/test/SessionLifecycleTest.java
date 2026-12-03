package com.wiyuka.multiserver.test;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.MultiServerConfig;
import com.wiyuka.multiserver.session.ServerSession;
import com.wiyuka.multiserver.session.SessionManager;
import com.wiyuka.multiserver.ui.SessionScreen;
import com.wiyuka.multiserver.ui.SwitchAnimation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.gui.screen.world.WorldListWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

public final class SessionLifecycleTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(client -> MultiServerClient.manager().animation().setStyle(SwitchAnimation.Style.FADE));
        Path root = Path.of(System.getProperty("multiserver.test.root"), "lifecycle-" + System.currentTimeMillis());
        try (TestResourcePacks packs = new TestResourcePacks();
             LocalTestServer a = new LocalTestServer(root, "server-a", packs.a);
             LocalTestServer b = new LocalTestServer(root, "server-b");
             LocalTestServer c = new LocalTestServer(root, "server-c");
             LocalTestServer d = new LocalTestServer(root, "server-d")) {
            context.waitFor(client -> a.ready() && b.ready() && c.ready() && d.ready(), 16_000);
            ServerSession first = connect(context, "A", a.port);
            ServerSession second = connect(context, "B", b.port);
            ServerSession third = connect(context, "C", c.port);
            ServerSession fourth = connect(context, "D", d.port);
            context.runOnClient(client -> {
                var manager = MultiServerClient.manager();
                check(manager.maxSessions() == 4 && !manager.prepareLocalWorld("full")
                                && !manager.prepareConnection(new ServerInfo("Extra", "unused", ServerInfo.ServerType.OTHER))
                                && manager.sessions().size() == 4 && manager.selected() == fourth,
                        "A full panel rejects both local and remote launches without replacing the foreground");
            });
            disconnectFromPauseMenu(context);
            context.waitTicks(20);
            context.runOnClient(client -> {
                var manager = MultiServerClient.manager();
                check(manager.sessions().size() == 3 && !manager.sessions().contains(fourth),
                        "The vanilla Disconnect button removes only its own session");
                check(manager.selected() == first && client.world == first.state.world && client.player == first.state.player
                                && client.currentScreen == null,
                        "The vanilla Disconnect button returns to a live world instead of the server list");
                for (var session : List.of(first, second, third)) check(session.isOpen() && session.state.world != null,
                        "Each of the other three contexts survives the vanilla Disconnect button");
            });
            for (var server : List.of(a, b, c)) check(server.command("list").contains("1 of a max"), "Surviving sessions remain logged in");
            for (var session : List.of(second, third)) {
                activate(context, session);
                disconnectFromPauseMenu(context);
            }
            disconnectFromPauseMenu(context);
            context.waitFor(client -> client.world == null && client.currentScreen instanceof MultiplayerScreen
                    && MultiServerClient.manager().sessions().isEmpty(), 1000);
            context.setScreen(TitleScreen::new);

            var local = context.worldBuilder().create();
            var save = local.getWorldSave();
            var localServer = context.computeOnClient(client -> client.getServer());
            ServerSession localSession = context.computeOnClient(client -> MultiServerClient.manager().selected());
            check(localSession != null && localSession.state.world != null, "A singleplayer world is registered as a session");
            local.getServer().runCommand("give @a minecraft:diamond 9");
            local.getServer().runCommand("setblock 0 -60 0 minecraft:gold_block");
            context.waitFor(client -> client.player.getInventory().count(Items.DIAMOND) == 9, 1000);
            var originalWorld = context.computeOnClient(client -> client.world);
            var originalAtlas = context.computeOnClient(client -> client.getTextureManager()
                    .getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE).getGlTexture());
            try (ServerSocket pending = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                context.runOnClient(client -> ConnectScreen.connect(new SessionScreen(MultiServerClient.manager()), client,
                        ServerAddress.parse("127.0.0.1:" + pending.getLocalPort()),
                        new ServerInfo("Pending", "127.0.0.1:" + pending.getLocalPort(), ServerInfo.ServerType.OTHER), false, null));
                context.waitFor(client -> MultiServerClient.manager().selected().connection != null, 1000);
                press(context, ScreenTexts.CANCEL);
                context.waitFor(client -> client.world == originalWorld && client.currentScreen == null, 1000);
                context.runOnClient(client -> check(client.getServer() == localServer && localSession.isOpen(),
                        "Cancelling a remote login restores the existing singleplayer session"));
            }
            ServerSession remoteA = connect(context, "A", a.port);
            ServerSession remoteB = connect(context, "B", b.port);
            ServerSession remoteC = connect(context, "C", c.port);
            context.runOnClient(client -> check(!client.isInSingleplayer() && client.getServer() == null
                            && MultiServerClient.manager().sessions().size() == 4 && localSession.isOpen(),
                    "Singleplayer plus three servers share the four slots with the correct foreground mode"));
            check(!localServer.isStopping(), "Joining remote servers keeps the integrated server running");
            long worldTime = local.getServer().computeOnServer(server -> server.getOverworld().getTime());
            context.waitTicks(25);
            check(local.getServer().computeOnServer(server -> server.getOverworld().getTime()) > worldTime,
                    "The integrated server continues ticking in the background");
            context.runOnClient(client -> MultiServerClient.handleKey(client.getWindow().getHandle(), GLFW.GLFW_PRESS,
                    new KeyInput(GLFW.GLFW_KEY_RIGHT, 0, GLFW.GLFW_MOD_ALT)));
            context.waitFor(client -> MultiServerClient.manager().selected() == localSession && client.getOverlay() == null, 1000);
            context.runOnClient(client -> check(client.getServer() == localServer && client.isInSingleplayer()
                            && client.world == originalWorld && client.player.getInventory().count(Items.DIAMOND) == 9
                            && client.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE).getGlTexture() == originalAtlas,
                    "The shortcut restores the same singleplayer world, inventory, integrated server and cached resources"));
            activate(context, remoteA);
            disconnectFromPauseMenu(context);
            context.runOnClient(client -> check(MultiServerClient.manager().selected() == localSession
                            && client.world == originalWorld && remoteB.isOpen() && remoteC.isOpen(),
                    "Disconnecting a remote server returns to singleplayer and keeps the other servers alive"));
            // 关闭隐藏的本地世界时要保存，且不能影响前台的远程世界
            activate(context, remoteB);
            context.runOnClient(client -> MultiServerClient.manager().disconnect(localSession));
            context.waitFor(client -> localServer.isStopping(), 1000);
            context.runOnClient(client -> check(client.world == remoteB.state.world && remoteB.isOpen() && remoteC.isOpen(),
                    "Closing the background singleplayer session preserves remote sessions"));
            activate(context, remoteC);
            disconnectFromPauseMenu(context);
            disconnectFromPauseMenu(context);
            context.setScreen(TitleScreen::new);
            var reopened = save.open();
            check(reopened.getServer().computeOnServer(server -> server.getOverworld().getBlockState(new BlockPos(0, -60, 0)).isOf(Blocks.GOLD_BLOCK)),
                    "The singleplayer save retains its block changes after reopening");
            context.waitFor(client -> client.player.getInventory().count(Items.DIAMOND) == 9, 1000);
            var reopenedServer = context.computeOnClient(client -> client.getServer());
            var reopenedSession = context.computeOnClient(client -> MultiServerClient.manager().selected());
            ServerSession survivor = connect(context, "B", b.port);
            activate(context, reopenedSession);
            disconnectFromPauseMenu(context);
            context.waitFor(client -> reopenedServer.isStopping(), 1000);
            context.runOnClient(client -> check(client.world == survivor.state.world && survivor.isOpen()
                            && !client.isInSingleplayer() && client.currentScreen == null,
                    "Save and Quit from the local pause menu restores the remaining remote session"));
            disconnectFromPauseMenu(context);
            context.setScreen(TitleScreen::new);
            save.open();
            disconnectFromPauseMenu(context);
            context.waitFor(client -> client.world == null && client.currentScreen instanceof TitleScreen
                    && MultiServerClient.manager().sessions().isEmpty(), 1000);
            var originalRemote = connect(context, "A", a.port);
            long logins = a.loginCount();
            context.runOnClient(client -> MultiServerClient.manager().openScreen());
            press(context, Text.translatable("menu.singleplayer"));
            context.runOnClient(client -> {
                check(client.currentScreen instanceof SelectWorldScreen, "Left button opens vanilla world picker");
                client.currentScreen.close();
                check(client.currentScreen instanceof SessionScreen && MultiServerClient.manager().selected() == originalRemote
                                && MultiServerClient.manager().sessions().size() == 1,
                        "Cancelling the world picker keeps the server and consumes no slot");
            });
            press(context, Text.translatable("multiserver.connect"));
            context.runOnClient(client -> {
                check(client.currentScreen instanceof MultiplayerScreen, "Right button opens vanilla server list");
                client.currentScreen.close();
            });
            press(context, Text.translatable("menu.singleplayer"));
            String directoryName = save.getSaveDirectory().getFileName().toString();
            context.waitFor(client -> findSave(client.currentScreen, directoryName) != null, 1000);
            context.runOnClient(client -> findSave(client.currentScreen, directoryName).play());
            context.waitFor(client -> client.currentScreen == null && client.player != null && client.isInSingleplayer()
                    && client.player.getInventory().count(Items.DIAMOND) == 9, 4000);
            var fromSlot = context.computeOnClient(client -> MultiServerClient.manager().selected());
            context.runOnClient(client -> check(fromSlot.localServer == client.getServer() && fromSlot != originalRemote
                            && MultiServerClient.manager().sessions().size() == 2,
                    "The existing save owns its own slot and integrated server"));
            activate(context, originalRemote);
            context.runOnClient(client -> check(client.world == originalRemote.state.world && client.currentScreen == null
                            && !client.isInSingleplayer(), "Switching back restores the live remote world"));
            check(a.command("list").contains("1 of a max") && a.loginCount() == logins,
                    "The remote player stayed online without reconnecting during the local launch");
            activate(context, fromSlot);
            disconnectFromPauseMenu(context);
            context.runOnClient(client -> check(MultiServerClient.manager().selected() == originalRemote
                            && originalRemote.isOpen(), "Save and quit returns to the original server"));
            disconnectFromPauseMenu(context);
            context.setScreen(TitleScreen::new);
            Path config = root.resolve("config-test/multiserver.properties");
            check(MultiServerConfig.loadMaxSessions(config) == 4 && Files.exists(config), "Missing config is generated");
            for (String input : List.of("1", "7", "64", "0", "65", "oops")) {
                String contents = "maxSessions=" + input;
                Files.writeString(config, contents);
                int expected = List.of("1", "7", "64").contains(input) ? Integer.parseInt(input) : 4;
                check(MultiServerConfig.loadMaxSessions(config) == expected && Files.readString(config).equals(contents),
                        "Config value " + input + " is handled without overwriting it");
            }
            Files.writeString(config, "maxSessions=7");
            context.runOnClient(client -> {
                var panel = new SessionScreen(new SessionManager(client, MultiServerConfig.loadMaxSessions(config)));
                client.setScreen(panel);
                panel.resize(320, 240); // two rows, four slots on page one and three on page two
                String label = Text.translatable("menu.singleplayer").getString();
                check(panel.children().stream().filter(child -> child instanceof ButtonWidget widget && widget.getMessage().getString().equals(label)).count() == 4,
                        "First page of a seven-slot config has four slots");
            });
            press(context, Text.literal("▶"));
            context.runOnClient(client -> {
                String label = Text.translatable("menu.singleplayer").getString();
                check(client.currentScreen.children().stream().filter(child -> child instanceof ButtonWidget widget && widget.getMessage().getString().equals(label)).count() == 3,
                        "Last page of a seven-slot config has three slots");
            });
            context.setScreen(TitleScreen::new);
            Files.writeString(root.resolve("PASS.txt"), "PASS: remote/local lifecycle, reopening a save from an online server without reconnect, cancel and capacity checks, config generation/validation, seven-slot pagination.\n");
            MultiServerClient.LOGGER.info("MULTISERVER LIFECYCLE PASSED: {}", root);
        } catch (Exception exception) {
            throw new AssertionError("Session lifecycle failed; logs: " + root, exception);
        }
    }

    private static WorldListWidget.WorldEntry findSave(net.minecraft.client.gui.screen.Screen screen, String directory) {
        if (!(screen instanceof SelectWorldScreen)) return null;
        return screen.children().stream().filter(WorldListWidget.class::isInstance).map(WorldListWidget.class::cast)
                .flatMap(list -> list.children().stream()).filter(WorldListWidget.WorldEntry.class::isInstance)
                .map(WorldListWidget.WorldEntry.class::cast).filter(entry -> entry.getLevel().getName().equals(directory))
                .findFirst().orElse(null);
    }

    private static ServerSession connect(ClientGameTestContext context, String name, int port) {
        context.runOnClient(client -> {
            ServerInfo info = new ServerInfo(name, "127.0.0.1:" + port, ServerInfo.ServerType.OTHER);
            info.setResourcePackPolicy(ServerInfo.ResourcePackPolicy.ENABLED);
            ConnectScreen.connect(new SessionScreen(MultiServerClient.manager()), client, ServerAddress.parse(info.address), info, false, null);
        });
        context.waitFor(client -> client.player != null && client.currentScreen == null && client.getOverlay() == null
                && MultiServerClient.manager().selected().server.name.equals(name), 4000);
        return context.computeOnClient(client -> MultiServerClient.manager().selected());
    }

    private static void activate(ClientGameTestContext context, ServerSession session) {
        context.runOnClient(client -> {
            MultiServerClient.manager().animation().cancel();
            MultiServerClient.manager().activate(session);
        });
        context.waitTicks(5);
    }

    private static void disconnectFromPauseMenu(ClientGameTestContext context) {
        context.setScreen(() -> new GameMenuScreen(true));
        press(context, context.computeOnClient(client -> ScreenTexts.returnToMenuOrDisconnect(client.isInSingleplayer())));
        context.waitTicks(5);
    }

    private static void press(ClientGameTestContext context, net.minecraft.text.Text label) {
        context.runOnClient(client -> client.currentScreen.children().stream()
                .filter(child -> child instanceof ButtonWidget button && button.getMessage().getString().equals(label.getString()))
                .map(child -> (ButtonWidget) child).findFirst().orElseThrow()
                .onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0)));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        MultiServerClient.LOGGER.info("PASS: {}", message);
    }
}
