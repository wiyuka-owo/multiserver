package com.wiyuka.multiserver.compat.flashback;

import com.moulberry.flashback.Flashback;
import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.compat.flashback.io.ReplayCapture;
import com.wiyuka.multiserver.compat.flashback.io.OwnerModelParts;
import com.wiyuka.multiserver.compat.flashback.routing.FlashbackRoutes;
import com.wiyuka.multiserver.recording.RecordingMode;
import com.wiyuka.multiserver.recording.SessionRecordings;
import com.wiyuka.multiserver.session.ServerSession;
import com.wiyuka.multiserver.session.SessionManager;
import com.wiyuka.multiserver.ui.ReplaySaveScreen;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BundleS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.text.Text;

/** Session state, routing registration, and decisions live on the client thread; ZIP work does not. */
public final class FlashbackRecordings implements SessionRecordings {
    private record Active(ReplayCapture capture, int part, long startedAt) {}
    private record Finished(Path directory, String name, int part) {}
    private final MinecraftClient client;
    private final SessionManager sessions;
    private final Map<ServerSession, Active> active = new IdentityHashMap<>();
    private final Map<ServerSession, OwnerModelParts> appearances = new IdentityHashMap<>();
    private final Map<ServerSession, Integer> parts = new IdentityHashMap<>();
    private final Set<ServerSession> failed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ArrayDeque<Finished> decisions = new ArrayDeque<>();
    private final ExecutorService exports = Executors.newSingleThreadExecutor(r -> new Thread(r, "MultiServer replay export"));
    private ReplaySaveScreen prompt;
    private boolean stopping;
    private long tick;

    public FlashbackRecordings(MinecraftClient client, SessionManager sessions) {
        this.client = client;
        this.sessions = sessions;
    }

    private boolean wanted(ServerSession owner) {
        return !stopping && owner.joined && owner.isOpen() && !Flashback.isInReplay()
                && !Flashback.isExporting() && Flashback.getReplayServer() == null
                && (sessions.recordingMode() == RecordingMode.ALL
                    || sessions.recordingMode() == RecordingMode.FOREGROUND && sessions.selected() == owner);
    }

    @Override public void joined(ServerSession owner) {
        if (owner.joined && !Flashback.isInReplay()) appearances.computeIfAbsent(owner, ignored -> new OwnerModelParts(client));
        if (active.containsKey(owner) || failed.contains(owner) || !wanted(owner)) return;
        sessions.inSession(owner, () -> {
            if (client.world == null || client.player == null || client.interactionManager == null
                    || client.player.networkHandler.getConnection() != owner.connection) return;
            try {
                ReplayCapture capture = ReplayCapture.start(client, owner, appearances.get(owner));
                int part = parts.merge(owner, 1, Integer::sum);
                active.put(owner, new Active(capture, part, tick));
                FlashbackRoutes.attach(owner.connection, capture.recorder());
            } catch (RuntimeException | LinkageError e) {
                failed.add(owner);
                if (active.containsKey(owner)) finish(owner, false, e);
                else error(owner.server.name, e);
            }
        });
    }

    @Override public void packet(Packet<?> packet, PacketListener listener) {
        if ((packet instanceof EntityTrackerUpdateS2CPacket || packet instanceof BundleS2CPacket)
                && listener instanceof ClientPlayNetworkHandler play && client.player != null
                && client.player.networkHandler == play) {
            var appearance = appearances.get(sessions.appliedSession());
            if (appearance != null) observeAppearance(appearance, packet);
        }
        FlashbackRoutes.record(packet, listener);
    }

    private void observeAppearance(OwnerModelParts appearance, Packet<?> packet) {
        if (packet instanceof EntityTrackerUpdateS2CPacket data) appearance.observe(client.player, data);
        else if (packet instanceof BundleS2CPacket bundle) {
            for (var entry : bundle.getPackets()) {
                if (entry instanceof EntityTrackerUpdateS2CPacket data) appearance.observe(client.player, data);
            }
        }
    }

    @Override public void leavingForeground(ServerSession owner) {
        if (sessions.recordingMode() == RecordingMode.FOREGROUND) finish(owner, false);
    }

    @Override public void closing(ServerSession owner, boolean manual) {
        finish(owner, manual && sessions.recordingMode() == RecordingMode.ALL);
        failed.remove(owner);
        parts.remove(owner);
        appearances.remove(owner);
    }

    @Override public void modeChanged() {
        for (ServerSession owner : List.copyOf(active.keySet())) if (!wanted(owner)) finish(owner, false);
        failed.clear();
        for (ServerSession owner : sessions.sessions()) joined(owner);
    }

    @Override public void tick() {
        for (ServerSession owner : sessions.sessions()) {
            joined(owner);
            Active writing = active.get(owner);
            // start() already wrote a bootstrap tick; never count it twice.
            if (writing == null || writing.startedAt == tick) continue;
            try {
                FlashbackRoutes.checkHealthy(writing.capture.recorder());
                sessions.inSession(owner, writing.capture::tick);
            } catch (RuntimeException | LinkageError e) {
                failed.add(owner);
                finish(owner, false, e);
            }
        }
        tick++;
        if (!decisions.isEmpty() && client.getOverlay() == null && (prompt == null || client.currentScreen != prompt)) ask();
    }

    private void finish(ServerSession owner, boolean ask) {
        finish(owner, ask, null);
    }

    private void finish(ServerSession owner, boolean ask, Throwable failure) {
        Active old = active.remove(owner);
        if (old == null) return;
        // A disconnect can arrive between the last routed packet and the next health check.
        RuntimeException routingFailure = FlashbackRoutes.detach(owner.connection, old.capture.recorder());
        Throwable problem = failure != null ? failure : routingFailure;
        if (routingFailure != null && routingFailure != problem) problem.addSuppressed(routingFailure);
        try {
            sessions.inSession(owner, () -> {
                if (problem != null) {
                    failed.add(owner);
                    Path retained = old.capture.finishIncomplete();
                    error(owner.server.name, new IllegalStateException("Incomplete replay; raw files retained at " + retained, problem));
                    return;
                }
                var done = new Finished(old.capture.finish(), owner.server.name, old.part);
                if (ask) decisions.add(done);
                else export(done, true);
            });
        } catch (RuntimeException | LinkageError e) {
            if (problem != null && e != problem) e.addSuppressed(problem);
            error(owner.server.name, e);
        }
    }

    private void ask() {
        Finished head = decisions.getFirst();
        Screen parent = client.currentScreen;
        prompt = new ReplaySaveScreen(head.name, save -> {
            if (decisions.peekFirst() != head) return;
            decisions.removeFirst();
            prompt = null;
            export(head, save);
            client.setScreen(parent);
        });
        client.setScreen(prompt);
    }

    private void export(Finished done, boolean save) {
        exports.execute(() -> {
            try {
                if (save) {
                    Path path = ReplayCapture.save(done.directory, done.name + " - part " + done.part);
                    MultiServerClient.LOGGER.info("Saved replay: {}", path);
                } else ReplayCapture.discard(done.directory);
            } catch (Exception | LinkageError e) {
                MultiServerClient.LOGGER.error("Replay source retained at {}", done.directory, e);
                client.execute(() -> error(done.name, e));
            }
        });
    }

    private void error(String name, Throwable e) {
        MultiServerClient.LOGGER.error("Recording error for {}", name, e);
        if (!stopping) SystemToast.show(client.getToastManager(), SystemToast.Type.PERIODIC_NOTIFICATION,
                Text.translatable("multiserver.replay.error", name), Text.translatable("multiserver.replay.check_log"));
    }

    @Override public void stop() {
        stopping = true;
        for (ServerSession owner : List.copyOf(active.keySet())) finish(owner, false);
        while (!decisions.isEmpty()) export(decisions.removeFirst(), true);
        exports.shutdown();
        try {
            if (!exports.awaitTermination(30, TimeUnit.SECONDS))
                MultiServerClient.LOGGER.warn("Waiting for remaining replay exports on shutdown");
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
}
