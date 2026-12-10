package com.wiyuka.multiserver.session;

import com.wiyuka.multiserver.resource.SessionResourcePacks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;

public final class ServerSession {
    public final ServerInfo server;
    public final ClientState state;
    public final SessionResourcePacks resourcePacks;
    public IntegratedServer localServer;
    public ServerSession returnSession;
    public ClientConnection connection;
    public boolean joined;
    boolean invalidSession;
    boolean manualDisconnect;
    public boolean closed;
    public Text disconnectReason;

    public ServerSession(ServerInfo server, MinecraftClient client) {
        this.server = server;
        this.state = new ClientState(client);
        this.resourcePacks = new SessionResourcePacks(client, this);
        this.localServer = client.getServer();
    }

    public boolean isOpen() {
        return !closed && (connection == null || connection.isOpen());
    }

    public boolean canSwitchTo() {
        return joined && isOpen();
    }

    // dirty flag
    void markClosed(Text reason) {
        closed = true;
        disconnectReason = reason;
    }

    // 调用前把这个会话的状态应用到 client
    void tickBackground(MinecraftClient client) {
        if (!connection.isOpen()) {
            connection.handleDisconnection();
            return;
        }
        if (client.world == null || client.player == null || client.interactionManager == null) {
            connection.tick();
            return;
        }

        client.player.input = new Input();
        client.world.getTickManager().step();
        client.interactionManager.tick();
        if (closed) return;

        client.world.runQueuedChunkUpdates();
        client.world.getChunkManager().getLightingProvider().doLightUpdates();
        client.getMessageHandler().processDelayedMessages();
        client.inGameHud.tick(false);
        client.world.tickEntities();
        client.world.tick(() -> true);

        if (client.currentScreen instanceof LevelLoadingScreen loading) {
            loading.tick();
        }
        connection.send(ClientTickEndC2SPacket.INSTANCE);
    }
}
