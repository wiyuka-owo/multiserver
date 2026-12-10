package com.wiyuka.multiserver.session;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.MultiServerConfig;
import com.wiyuka.multiserver.mixin.CommonHandlerAccessor;
import com.wiyuka.multiserver.resource.SessionPackCoordinator;
import com.wiyuka.multiserver.recording.FlashbackVersion;
import com.wiyuka.multiserver.recording.RecordingMode;
import com.wiyuka.multiserver.recording.SessionRecordings;
import com.wiyuka.multiserver.ui.SessionScreen;
import com.wiyuka.multiserver.ui.SwitchAnimation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.session.report.ReporterEnvironment;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.text.Text;

public final class SessionManager {
    private int maxSessions;
    private RecordingMode recordingMode = RecordingMode.ALL;
    private SessionRecordings recordings = SessionRecordings.NONE;

    private final MinecraftClient client;
    private final List<ServerSession> sessions = new ArrayList<>();
    private final Set<ClientConnection> retiredConnections = Collections.newSetFromMap(new WeakHashMap<>());
    private final SwitchAnimation animation = new SwitchAnimation();
    private final SessionPackCoordinator resourcePacks;
    private final VisibleClient visible;
    private final WorldSaves worldSaves;

    private ServerSession selected;
    private ServerSession context;
    private boolean stopping;
    private Text notice = Text.empty();

    public SessionManager(MinecraftClient client, int maxSessions) {
        this.client = client;
        this.maxSessions = maxSessions;
        this.resourcePacks = new SessionPackCoordinator(client, this);
        this.visible = new VisibleClient(client);
        this.worldSaves = new WorldSaves(client);
    }

    public List<ServerSession> sessions() {
        return List.copyOf(sessions);
    }

    public ServerSession selected() {
        return selected;
    }

    public int maxSessions() {
        return maxSessions;
    }

    public void initializeRecordings(RecordingMode initial) {
        recordingMode = initial;
        if (FlashbackVersion.supported()) {
            recordings = new com.wiyuka.multiserver.compat.flashback.FlashbackRecordings(client, this);
        }
    }

    public RecordingMode recordingMode() { return recordingMode; }

    public void setRecordingMode(RecordingMode mode) {
        if (recordingMode == mode) return;
        recordingMode = java.util.Objects.requireNonNull(mode);
        recordings.modeChanged();
    }

    /** Main thread only: unlike selected(), reflects the temporarily applied background context. */
    public ServerSession appliedSession() { return context == null ? selected : context; }

    public void setMaxSessions(int limit) {
        if (!MultiServerConfig.valid(limit)) throw new IllegalArgumentException("Invalid session limit");
        // The cap controls admission, not the lifetime of already-connected worlds.
        maxSessions = limit;
    }

    public SwitchAnimation animation() {
        return animation;
    }

    public Text notice() {
        return notice;
    }

    public SessionPackCoordinator resourcePacks() {
        return resourcePacks;
    }

    public boolean isRetired(ClientConnection connection) {
        return retiredConnections.contains(connection);
    }

    public boolean isBackground() {
        return client.isOnThread() && context != null && context != selected;
    }

    public ServerSession find(ClientConnection connection) {
        for (ServerSession session : sessions) {
            if (session.connection == connection) {
                return session;
            }
        }
        return null;
    }

    public boolean prepareConnection(ServerInfo server) {
        if (stopping || isBackground() || client.currentScreen instanceof ConnectScreen) return false;

        for (ServerSession session : sessions) {
            if (session.localServer == null && session.canSwitchTo() && session.server.address.equalsIgnoreCase(server.address)) {
                activate(session);
                return false;
            }
        }

        return beginSession(server, false);
    }

    // Vanilla has confirmed the save. Merely browsing, cancelling or selecting a
    // locked save never detaches the foreground session.
    public boolean prepareLocalWorld(String name) {
        if (stopping || isBackground()) return false;
        return beginSession(new ServerInfo(name, "", ServerInfo.ServerType.OTHER), true);
    }

    private boolean beginSession(ServerInfo server, boolean local) {
        if (sessions.stream().filter(session -> !session.closed).count() >= maxSessions) {
            showNotice(Text.translatable("multiserver.limit", maxSessions));
            return false;
        }
        if (selected != null && !selected.joined) return false;

        animation.cancel();
        ServerSession previous = selected;
        suspendSelected();
        // A world-loading/progress screen belongs to this launch, not to the old session.
        if (local && previous != null) previous.state.screen = null;
        visible.clearWorld();
        visible.installFreshUi(local ? ReporterEnvironment.ofIntegratedServer() : ReporterEnvironment.ofThirdPartyServer(server.address));

        selected = new ServerSession(server, client);
        selected.returnSession = previous;
        sessions.add(selected);
        notice = Text.empty();
        return true;
    }

    public void bindLocalWorld(ClientConnection connection) {
        // startIntegratedServer installed both objects; bind before the first login tick.
        selected.localServer = client.getServer();
        bind(selected, connection);
    }

    public void bind(ClientConnection connection) {
        if (!client.isOnThread() || find(connection) != null || isRetired(connection)) return;
        if (selected != null && !selected.joined && selected.connection == null) {
            bind(selected, connection);
        }
    }

    public void bind(ServerSession owner, ClientConnection connection) {
        if (owner.closed || !sessions.contains(owner)) {
            retiredConnections.add(connection);
            connection.disconnect(Text.translatable("multiserver.connection_cancelled"));
        } else if (owner.connection == null) {
            owner.connection = connection;
        }
    }

    public void cancelAttempt(ServerSession attempt) {
        if (attempt.closed || !sessions.contains(attempt)) return;
        attempt.markClosed(Text.translatable("multiserver.connection_cancelled"));
        if (attempt.connection != null) {
            attempt.connection.disconnect(attempt.disconnectReason);
        }
    }

    public void joined(ClientPlayNetworkHandler handler) {
        ServerSession session = find(handler.getConnection());
        if (session == null) return;
        session.joined = true;
        session.returnSession = null;
        session.state.capture(client);
        recordings.joined(session);
        MultiServerClient.LOGGER.info("Session joined: {} ({} connections)", session.server.name, sessions.size());
    }

    public boolean disconnected(ClientConnection connection, Text reason) {
        if (isRetired(connection)) return true;
        ServerSession session = find(connection);
        if (session == null) return false;

        session.markClosed(reason);
        return true;
    }

    public void loginFailed(ClientConnection connection, Text reason, boolean invalidSession) {
        if (!client.isOnThread()) return;
        ServerSession attempt = find(connection);
        if (attempt == null || attempt.joined || attempt.closed) return;
        attempt.invalidSession = invalidSession;
        attempt.markClosed(reason);
    }

    public void applyPacket(PacketListener listener, Runnable action) {
        applyPacket(null, listener, action);
    }

    public void applyPacket(Packet<?> packet, PacketListener listener, Runnable action) {
        if (!(listener instanceof ClientCommonNetworkHandler)) {
            action.run();
            return;
        }

        ClientConnection connection = ((CommonHandlerAccessor) listener).multiserver$getConnection();
        if (isRetired(connection)) return;

        ServerSession session = find(connection);
        if (session == null) {
            action.run();
        } else if (!session.closed) {
            if (packet == null || recordings == SessionRecordings.NONE) inSession(session, action);
            else inSession(session, () -> {
                recordings.packet(packet, listener);
                action.run();
            });
        }
    }

    public void inSession(ServerSession session, Runnable action) {
        if (!client.isOnThread()) {
            throw new IllegalStateException("Session state belongs to the client thread");
        }

        ServerSession current = context == null ? selected : context;
        if (session == current) {
            try {
                action.run();
            } finally {
                session.state.capture(client);
            }
            return;
        }

        // 包处理器会读写 MinecraftClient 的共享字段，调用方也可能是后台会话，失败时同样要还原
        ClientState previous = new ClientState(client);
        ServerSession previousContext = context;
        context = session;
        session.state.apply(client);

        try {
            action.run();
        } finally {
            session.state.capture(client);
            previous.apply(client);
            context = previousContext;
        }
    }

    public void tick() {
        if (stopping) return;

        worldSaves.tick();
        tickAnimationAndInputs();
        tickSelectedSessionState();
        tickBackgroundSessions();

        removeClosedSessions();
        resourcePacks.tick();
        recordings.tick();
    }

    private void tickAnimationAndInputs() {
        animation.tick();
        if (animation.isGlitchActive() && client.player != null) {
            client.player.input = new Input();
            KeyBinding.unpressAll();
        }
    }

    private void tickSelectedSessionState() {
        if (selected == null) return;

        selected.state.capture(client);
        if (!selected.closed && !selected.joined && isExitScreen(client.currentScreen)) {
            selected.markClosed(Text.translatable("multiserver.connection_cancelled"));
        }
    }

    private boolean isExitScreen(Screen screen) {
        return screen instanceof DisconnectedScreen
                || screen instanceof SessionScreen
                || screen instanceof MultiplayerScreen
                || screen instanceof TitleScreen;
    }

    private void tickBackgroundSessions() {
        for (ServerSession session : List.copyOf(sessions)) {
            if (session == selected || session.closed || session.connection == null) continue;

            try {
                inSession(session, () -> session.tickBackground(client));
            } catch (RuntimeException exception) {
                MultiServerClient.LOGGER.error("Background session failed: {}", session.server.name, exception);
                Text reason = Text.translatable("multiserver.background_error");
                session.connection.disconnect(reason);
                session.markClosed(reason);
            }
        }
    }

    public void cycle(int direction) {
        if (sessions.size() < 2) return;
        if (selected != null && !selected.joined) return;

        int index = sessions.indexOf(selected);
        ServerSession target = sessions.get(Math.floorMod(index + direction, sessions.size()));
        requestSwitch(target, direction);
    }

    public void requestSwitch(ServerSession target, int direction) {
        if (animation.isSwitchPending() || target == selected || !target.canSwitchTo()) return;

        ServerSession source = selected;
        visible.finishInteraction();
        client.setScreen(null);

        animation.start(
                target.server.name,
                direction,
                () -> activate(target),
                () -> sessions.contains(target) && target.isOpen() && selected == (animation.incoming() ? target : source)
        );
    }

    public void activate(ServerSession target) {
        if (!sessions.contains(target) || target.closed) return;
        if (target == selected) {
            client.setScreen(null);
            return;
        }

        suspendSelected();
        selected = target;
        target.state.apply(client);

        if (client.player != null) {
            client.player.input = new KeyboardInput(client.options);
        }

        visible.attachRenderers(() -> resourcePacks.activate(target.resourcePacks));
        visible.restoreScreen(target.state.screen);

        client.updateWindowTitle();
        target.state.capture(client);
        recordings.joined(target);
        MultiServerClient.LOGGER.info("Visible session: {}", target.server.name);
    }

    private void suspendSelected() {
        if (selected == null || selected.closed) return;

        recordings.leavingForeground(selected);
        visible.finishInteraction();
        visible.releaseInput();
        selected.state.capture(client);

        if (VisibleClient.isSessionMenu(selected.state.screen)) {
            selected.state.screen = null;
        }
    }

    public void disconnect(ServerSession session) {
        disconnect(session, Text.translatable("multiserver.disconnected"));
    }

    public boolean disconnectSelected(Text reason) {
        if (selected == null) return false;
        disconnect(selected, reason);
        return true;
    }

    private void disconnect(ServerSession session, Text reason) {
        if (!sessions.contains(session)) return;

        if (!session.closed) session.manualDisconnect = true;
        session.markClosed(reason);
        removeClosedSessions();

        boolean savingWorld = session.localServer != null;
        if (selected == null && !(savingWorld && worldSaves.showProgress())) {
            client.setScreen(exitScreen(session));
        }
    }

    private void removeClosedSessions() {
        ServerSession closing = selected != null && selected.closed ? selected : null;

        for (ServerSession session : List.copyOf(sessions)) {
            if (session.closed) cleanupClosedSession(session);
        }

        if (closing != null) {
            handleSelectedClosed(closing);
        }
    }

    private void cleanupClosedSession(ServerSession session) {
        recordings.closing(session, session.manualDisconnect);
        if (session.connection != null && session.connection.isOpen()) {
            session.connection.disconnect(Text.translatable("multiserver.disconnected"));
        }
        if (session.state.player != null) {
            session.state.player.networkHandler.unloadWorld();
        }
        if (session.connection != null) {
            retiredConnections.add(session.connection);
        }
        if (session.localServer != null) {
            worldSaves.add(session.localServer);
        }

        session.resourcePacks.close();
        sessions.remove(session);

        if (session.disconnectReason != null) {
            notice = Text.translatable("multiserver.session_closed", session.server.name, session.disconnectReason);
        }
    }

    private void handleSelectedClosed(ServerSession closing) {
        // Keep the vanilla auth failure screen (and optional re-login buttons) while
        // restoring the live world underneath. Never close or reconnect its socket.
        Screen loginError = closing.invalidSession && client.currentScreen instanceof DisconnectedScreen
                ? client.currentScreen : null;
        animation.cancel();
        visible.clearWorld();
        selected = null;

        if (!sessions.isEmpty()) {
            activate(sessions.contains(closing.returnSession) ? closing.returnSession : sessions.getFirst());
            if (loginError != null) client.setScreen(loginError);
            else client.inGameHud.setOverlayMessage(notice, false);
        } else if (!(client.currentScreen instanceof DisconnectedScreen)) {
            client.setScreen(new DisconnectedScreen(exitScreen(closing), Text.translatable("disconnect.lost"), notice));
        }
    }

    private static Screen exitScreen(ServerSession session) {
        return session.localServer == null ? new MultiplayerScreen(new TitleScreen()) : new TitleScreen();
    }

    public void openScreen() {
        animation.cancel();
        if (selected != null && (!selected.joined || client.world == null)) return;
        visible.closeContainer();
        client.setScreen(new SessionScreen(this));
    }

    public void showNotice(Text text) {
        notice = text;
        client.setScreen(new SessionScreen(this));
    }

    public void stop() {
        stopping = true;
        animation.cancel();
        recordings.stop();
        resourcePacks.cache().close();
        disconnectAllSessions();
        worldSaves.awaitAll();

        sessions.clear();
        selected = null;
    }

    private void disconnectAllSessions() {
        for (ServerSession session : sessions) {
            if (session.connection != null) {
                session.connection.disconnect(Text.translatable("multiserver.disconnected"));
            }
            if (session.localServer != null) {
                worldSaves.add(session.localServer);
            }
        }
    }
}
