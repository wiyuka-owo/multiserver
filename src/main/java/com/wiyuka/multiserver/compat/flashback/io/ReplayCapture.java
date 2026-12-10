package com.wiyuka.multiserver.compat.flashback.io;

import com.wiyuka.multiserver.mixin.flashback.io.RecorderAccess;
import com.wiyuka.multiserver.mixin.flashback.io.AsyncSaverAccess;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.record.Recorder;
import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.session.ServerSession;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.MinecraftClient;

/** One real Flashback writer and codec per session. Never publish them to Flashback.RECORDER. */
public final class ReplayCapture {
    // Only set on the render/client thread during a particular recorder's endTick.
    private static Recorder backgroundNetworkTick;
    private final MinecraftClient client;
    private final ServerSession owner;
    private final Recorder recorder;
    private final Path spool;
    private boolean finished;

    private ReplayCapture(MinecraftClient client, ServerSession owner, OwnerModelParts appearance) {
        this.client = client;
        this.owner = owner;
        recorder = new SessionRecorder(client, owner.connection, appearance);
        spool = ((AsyncSaverAccess) ((RecorderAccess) recorder).multiserver$saver()).multiserver$folder();
    }

    /** Call on the client thread with the owner's complete PLAY state installed. */
    public static ReplayCapture start(MinecraftClient client, ServerSession owner, OwnerModelParts appearance) {
        if (!client.isOnThread() || !hasPlayState(client, owner)) throw new IllegalStateException("Missing owning PLAY state");
        if (Flashback.isInReplay() || Flashback.isExporting()) throw new IllegalStateException("Cannot record a replay/export");
        var incompatible = Flashback.getRecordingIncompatibleMods();
        if (incompatible != null && !incompatible.isEmpty()) throw new IllegalStateException("Incompatible recording mods: " + incompatible);
        ReplayCapture capture = new ReplayCapture(client, owner, appearance);
        try {
            // This clears needsInitialSnapshot and writes this world's registries, chunks, entities and player.
            // No packets are routed to the writer until the bootstrap completes.
            capture.endTick(false);
            return capture;
        } catch (Exception | LinkageError failure) {
            try { capture.recorder.finish(); } catch (Exception | LinkageError closing) { failure.addSuppressed(closing); }
            throw new IllegalStateException("Flashback snapshot failed; raw files retained at " + capture.spool, failure);
        }
    }

    private static boolean hasPlayState(MinecraftClient client, ServerSession owner) {
        return client.world != null && client.player != null && client.interactionManager != null
                && client.player.networkHandler.getConnection() == owner.connection;
    }

    public Recorder recorder() { return recorder; }

    public static boolean tickingBackgroundNetwork(Recorder recorder) { return backgroundNetworkTick == recorder; }

    public void tick() {
        if (!client.isOnThread() || finished) throw new IllegalStateException("Invalid recorder tick");
        if (hasPlayState(client, owner)) endTick(false);
    }

    private void endTick(boolean last) {
        // The framebuffer is shared by every world. Never save an icon of another server or a menu.
        var access = (RecorderAccess) recorder;
        boolean suppressIcon = !access.multiserver$tookScreenshot() && (MultiServerClient.manager().selected() != owner
                || client.currentScreen != null || client.getOverlay() != null || !hasPlayState(client, owner));
        Recorder previous = backgroundNetworkTick;
        backgroundNetworkTick = MultiServerClient.manager().selected() != owner && owner.localServer == null ? recorder : null;
        if (suppressIcon) access.multiserver$setTookScreenshot(true);
        try {
            recorder.endTick(last);
        } finally {
            backgroundNetworkTick = previous;
            if (suppressIcon) access.multiserver$setTookScreenshot(false);
        }
    }

    /** Detach network routing first. Always stop the writer, even if final tick assembly fails. */
    public Path finish() {
        return finish(true);
    }

    /** A routing/tick failure already made the segment incomplete. Seal it for recovery only. */
    public Path finishIncomplete() {
        return finish(false);
    }

    private Path finish(boolean publishable) {
        if (!client.isOnThread() || finished) throw new IllegalStateException("Invalid recorder finish");
        finished = true;
        Throwable problem = null;
        try {
            if (client.player != null && client.player.networkHandler.getConnection() != owner.connection
                    || client.world != null && client.player == null && client.world != owner.state.world) {
                throw new IllegalStateException("Refusing to flush in a different session's world");
            }
            // During a network disconnect the play state may already be gone. The first
            // snapshot is complete: flush queued owned packets and seal without sampling a player.
            if (!hasPlayState(client, owner)) recorder.setPaused(true);
            endTick(true);
        } catch (Exception | LinkageError failure) {
            problem = failure;
        }
        try {
            recorder.finish();
        } catch (Exception | LinkageError failure) {
            if (problem == null) problem = failure;
            else if (failure != problem) problem.addSuppressed(failure);
        }
        if (problem != null) throw new IllegalStateException("Flashback finalization failed; raw files retained at " + spool, problem);
        return publishable ? ReplayArchive.register(spool) : spool;
    }

    /** Safe on a file worker after finish(). Does not change the Flashback quicksave option. */
    public static Path save(Path spool, String serverLabel) throws IOException {
        return ReplayArchive.save(spool, serverLabel);
    }

    /** Only for a confirmed explicit discard of a completed capture. */
    public static void discard(Path spool) throws IOException {
        ReplayArchive.discard(spool);
    }
}
