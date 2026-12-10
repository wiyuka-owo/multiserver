package com.wiyuka.multiserver.test;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.MultiServerConfig;
import com.wiyuka.multiserver.ui.SessionScreen;
import com.wiyuka.multiserver.ui.SessionSettingsScreen;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;

public final class SettingsRecoveryTest implements FabricClientGameTest {
    public static volatile String rejectionAddress;

    @Override
    public void runTest(ClientGameTestContext context) {
        var manager = MultiServerClient.manager();
        Path root = Path.of(System.getProperty("multiserver.test.root"), "settings-" + System.currentTimeMillis());
        boolean modMenu = FabricLoader.getInstance().isModLoaded("modmenu");
        boolean authMe = FabricLoader.getInstance().isModLoaded("authme");
        try (var a = new LocalTestServer(root, "first"); var b = new LocalTestServer(root, "second");
             var reject = new LocalTestServer(root, "requires-login", null, Map.of("online-mode", "true"))) {
            context.waitFor(client -> a.ready() && b.ready() && reject.ready(), 16_000);
            var first = SessionLifecycleTest.connect(context, "first", a.port);
            var second = SessionLifecycleTest.connect(context, "second", b.port);
            long logins = b.loginCount();
            Screen parent = context.computeOnClient(client -> new SessionScreen(manager));
            context.runOnClient(client -> client.setScreen(settings(parent, modMenu)));
            edit(context, "65");
            context.runOnClient(client -> check(!button(client.currentScreen, ScreenTexts.DONE).active, "65 rejected"));
            edit(context, "1");
            SessionLifecycleTest.press(context, ScreenTexts.CANCEL);
            context.runOnClient(client -> check(client.currentScreen == parent && manager.maxSessions() == 4, "Cancel leaves limit unchanged"));
            context.runOnClient(client -> client.setScreen(settings(parent, modMenu)));
            edit(context, "1");
            SessionLifecycleTest.press(context, ScreenTexts.DONE);
            context.waitTicks(2);
            context.runOnClient(client -> {
                check(client.currentScreen == parent && manager.maxSessions() == 1 && MultiServerConfig.loadMaxSessions(MultiServerConfig.file()) == 1,
                        "Saving from the settings screen updates the runtime cap and disk");
                check(manager.sessions().size() == 2 && first.isOpen() && second.isOpen(), "Both old connections survive lowering the cap");
                long occupied = parent.children().stream().filter(w -> w instanceof ButtonWidget btn
                        && btn.getMessage().getString().equals(Text.translatable("multiserver.disconnect").getString())).count();
                check(occupied == 2, "Sessions above the cap remain visible and manageable");
                check(!manager.prepareConnection(new ServerInfo("no room", "unused", ServerInfo.ServerType.OTHER)), "New session refused while over cap");
                client.setScreen(settings(parent, modMenu));
            });
            edit(context, "7");
            SessionLifecycleTest.press(context, ScreenTexts.DONE);
            rejectionAddress = "127.0.0.1:" + reject.port;
            context.runOnClient(client -> {
                ServerInfo target = new ServerInfo("requires-login", rejectionAddress, ServerInfo.ServerType.OTHER);
                ConnectScreen.connect(new MultiplayerScreen(parent), client, ServerAddress.parse(target.address), target, false, null);
            });
            context.waitFor(client -> client.currentScreen instanceof DisconnectedScreen && manager.selected() == second
                    && manager.sessions().size() == 2, 1200);
            context.runOnClient(client -> check(client.world == second.state.world && first.isOpen() && second.isOpen(),
                    "Only the rejected login is removed; original world and both sockets survive"));
            if (authMe) {
                SessionLifecycleTest.press(context, Text.translatable("gui.authme.button.relogin"));
                context.runOnClient(client -> {
                    check(client.currentScreen.getClass().getSimpleName().equals("AuthMethodScreen"), "Real Auth Me login-method UI opens");
                    // No personal login, browser or token is needed to test opening and cancelling this screen.
                    client.currentScreen.close();
                });
            }
            check(b.command("list").contains("1 of a max") && a.command("list").contains("1 of a max") && b.loginCount() == logins,
                    "Original servers confirm the player remained logged in (no reconnect)");
            context.runOnClient(client -> { manager.disconnect(first); manager.disconnect(second); client.setScreen(new TitleScreen()); });
            Files.writeString(root.resolve("PASS.txt"), "PASS: settings cap, persistence, cancellation, live sockets, locally rejected credentials; Mod Menu="
                    + modMenu + ", Auth Me login-method screen=" + authMe + ". No real credential used.\n");
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            rejectionAddress = null;
        }
    }

    private static Screen settings(Screen parent, boolean modMenu) {
        if (!modMenu) return new SessionSettingsScreen(parent);
        try {
            // Use the installed mod's real registry, without requiring it for the no-Mod-Menu run.
            Screen screen = (Screen) Class.forName("com.terraformersmc.modmenu.ModMenu")
                    .getMethod("getConfigScreen", String.class, Screen.class).invoke(null, "multiserver", parent);
            check(screen instanceof SessionSettingsScreen, "Real Mod Menu resolved the MultiServer entrypoint");
            return screen;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void edit(ClientGameTestContext context, String text) {
        context.runOnClient(client -> client.currentScreen.children().stream().filter(TextFieldWidget.class::isInstance)
                .map(TextFieldWidget.class::cast).findFirst().orElseThrow().setText(text));
    }

    private static ButtonWidget button(Screen screen, Text label) {
        return screen.children().stream().filter(w -> w instanceof ButtonWidget b && b.getMessage().getString().equals(label.getString()))
                .map(ButtonWidget.class::cast).findFirst().orElseThrow();
    }

    private static void check(boolean passed, String detail) {
        if (!passed) throw new AssertionError(detail);
        MultiServerClient.LOGGER.info("PASS: {}", detail);
    }
}
