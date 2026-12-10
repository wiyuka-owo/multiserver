package com.wiyuka.multiserver.session;

import com.wiyuka.multiserver.mixin.MinecraftClientAccessor;
import com.wiyuka.multiserver.ui.SessionScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.SocialInteractionsManager;
import net.minecraft.client.network.message.MessageHandler;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.session.report.AbuseReportContext;
import net.minecraft.client.session.report.ReporterEnvironment;
import net.minecraft.client.toast.ToastManager;

final class VisibleClient {
    private final MinecraftClient client;

    VisibleClient(MinecraftClient client) {
        this.client = client;
    }

    void clearWorld() {
        client.world = null;
        client.player = null;
        client.interactionManager = null;
        client.targetedEntity = null;
        client.crosshairTarget = null;

        MinecraftClientAccessor access = (MinecraftClientAccessor) client;
        access.multiserver$setCamera(null);
        access.multiserver$setServer(null);
        access.multiserver$setIntegratedServerRunning(false);
        access.multiserver$setIntegratedServerConnection(null);

        client.worldRenderer.setWorld(null);
        client.particleManager.setWorld(null);
        client.gameRenderer.reset();
        client.gameRenderer.setWorld(null);
        client.getSoundManager().stopAll();
    }

    void installFreshUi(ReporterEnvironment environment) {
        MinecraftClientAccessor access = (MinecraftClientAccessor) client;
        access.multiserver$setHud(new InGameHud(client));
        access.multiserver$setMessages(new MessageHandler(client));
        access.multiserver$setToasts(new ToastManager(client, client.options));
        access.multiserver$setSocial(new SocialInteractionsManager(client, access.multiserver$getUserApiService()));
        access.multiserver$setReports(AbuseReportContext.create(
                environment, access.multiserver$getUserApiService()));
    }

    // 世界应用到 client 后调用，资源在渲染器卸下期间切换
    void attachRenderers(Runnable swapResources) {
        client.getSoundManager().stopAll();
        client.getMusicTracker().stop();
        client.gameRenderer.reset();
        client.worldRenderer.setWorld(null);

        swapResources.run();

        client.worldRenderer.setWorld(client.world);
        client.particleManager.setWorld(client.world);
        client.gameRenderer.setWorld(client.world);
        client.getMapTextureManager().clear();
        client.setCameraEntity(client.player);
    }

    void restoreScreen(Screen screen) {
        client.currentScreen = null;
        client.setScreen(isSessionMenu(screen) ? null : screen);
    }

    void releaseInput() {
        if (client.player != null) {
            client.player.setSprinting(false);
            client.player.input = new Input();
        }
        KeyBinding.unpressAll();
    }

    void finishInteraction() {
        closeContainer();
        if (client.player != null && client.interactionManager != null) {
            client.interactionManager.cancelBlockBreaking();
            if (client.player.isUsingItem()) {
                client.interactionManager.stopUsingItem(client.player);
            }
        }
    }

    void closeContainer() {
        if (client.player != null && client.player.currentScreenHandler != client.player.playerScreenHandler) {
            client.player.closeHandledScreen();
        }
    }

    static boolean isSessionMenu(Screen screen) {
        return screen instanceof SessionScreen || screen instanceof MultiplayerScreen;
    }
}
