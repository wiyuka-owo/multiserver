package com.wiyuka.multiserver.session;

import com.wiyuka.multiserver.MultiServerClient;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;

final class WorldSaves {
    private final MinecraftClient client;
    private final List<IntegratedServer> saving = new ArrayList<>();

    private static final class SavingWorldScreen extends MessageScreen {
        SavingWorldScreen() { super(Text.translatable("menu.savingLevel")); }
    }

    WorldSaves(MinecraftClient client) {
        this.client = client;
    }

    void add(IntegratedServer server) {
        saving.add(server);
    }

    void tick() {
        saving.removeIf(IntegratedServer::isStopping);
        // A modal (e.g. Flashback's replay decision) can restore our screen after the server stops.
        // Only dismiss our own progress screen, whenever it is visible again.
        if (saving.isEmpty() && client.currentScreen instanceof SavingWorldScreen) {
            client.setScreen(new TitleScreen());
        }
    }

    boolean showProgress() {
        if (saving.isEmpty()) return false;
        client.setScreen(new SavingWorldScreen());
        return true;
    }

    void awaitAll() {
        for (IntegratedServer server : saving) {
            try {
                server.getThread().join();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                MultiServerClient.LOGGER.warn("Interrupted while saving a singleplayer world", exception);
                break;
            }
        }
        saving.clear();
    }
}
