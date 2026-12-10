package com.wiyuka.multiserver.compat.flashback.routing;

import com.moulberry.flashback.record.IgnoredPacketSet;
import com.moulberry.flashback.record.Recorder;
import com.wiyuka.multiserver.mixin.CommonHandlerAccessor;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.client.network.ClientConfigurationNetworkHandler;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkPhase;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.PacketType;

/** One owning connection per recorder. No managed recorder is ever published as Flashback.RECORDER. */
public final class FlashbackRoutes {
    private static final ConcurrentHashMap<ClientConnection, Recorder> ACTIVE = new ConcurrentHashMap<>();
    // Recorder failures belong to this generation only, and are only accessed on the client thread.
    private static final Map<Recorder, RuntimeException> FAILURES = new IdentityHashMap<>();

    private FlashbackRoutes() {}

    public static void attach(ClientConnection connection, Recorder recorder) {
        if (ACTIVE.putIfAbsent(connection, recorder) != null) throw new IllegalStateException("Recorder already attached");
    }

    public static RuntimeException detach(ClientConnection connection, Recorder recorder) {
        ACTIVE.remove(connection, recorder);
        return FAILURES.remove(recorder);
    }

    public static void checkHealthy(Recorder recorder) {
        RuntimeException failure = FAILURES.get(recorder);
        if (failure != null) throw failure;
    }

    private static void failed(Recorder recorder, Throwable cause) {
        FAILURES.putIfAbsent(recorder, new IllegalStateException("Stopped routing to failed Flashback recording", cause));
    }

    private static ClientConnection connection(PacketListener listener) {
        return ((CommonHandlerAccessor) listener).multiserver$getConnection();
    }

    /** Called on the client thread inside the owning MultiServer world, directly before packet.apply. */
    public static void record(Packet<?> packet, PacketListener listener) {
        if (packet instanceof RecordOnly<?> || !(listener instanceof ClientCommonNetworkHandler)) return;
        Recorder recorder = ACTIVE.get(connection(listener));
        if (recorder == null || FAILURES.containsKey(recorder)) return;
        try {
            if (recorder.isPaused()) return;
            if (listener instanceof ClientPlayNetworkHandler) recorder.writePacketAsync(packet, NetworkPhase.PLAY);
            else if (listener instanceof ClientConfigurationNetworkHandler) recorder.writePacketAsync(packet, NetworkPhase.CONFIGURATION);
        } catch (RuntimeException | LinkageError e) {
            // A recording-side failure must not suppress the original packet or close the player's socket.
            failed(recorder, e);
        }
    }

    public static Recorder attached(PacketListener listener) {
        return ACTIVE.get(connection(listener));
    }

    /** A handful of vanilla packets (e.g. configuration feature flags) are handled immediately on Netty.
     * Queue a local recording-only action on the SAME ordered batcher, not MinecraftClient.execute.
     * The original handler is never called twice; the recorder is never used from Netty.
     */
    public static <T extends PacketListener> void recordNettyHandled(Packet<T> packet, T listener, Recorder generation) {
        if (generation == null || IgnoredPacketSet.isIgnored(packet)) return;
        MinecraftClient.getInstance().getPacketApplyBatcher().add(listener, new RecordOnly<>(packet, generation));
    }

    private record RecordOnly<T extends PacketListener>(Packet<T> original, Recorder generation) implements Packet<T> {
        @Override public PacketType<? extends Packet<T>> getPacketType() { return original.getPacketType(); }
        @Override public void apply(T listener) {
            if (attached(listener) == generation) record(original, listener);
        }
    }

    /** Called after this individual connection transitions CONFIGURATION -> PLAY (including reconfiguration). */
    public static void configurationFinished(ClientConnection connection) {
        Recorder recorder = ACTIVE.get(connection);
        if (recorder != null && !FAILURES.containsKey(recorder) && connection.getPacketListener() instanceof ClientPlayNetworkHandler play) {
            // Queue all old-epoch data BEFORE changing either the async writer registry or its packet codec.
            try {
                recorder.flushPackets();
                recorder.setRegistryAccess(play.getRegistryManager());
            } catch (RuntimeException | LinkageError e) {
                failed(recorder, e);
            }
        }
    }

    /** Source is the *actual* receiver of a Flashback local block/sound/event recording callback. */
    public static Recorder local(Object source) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!client.isOnThread() || client.player == null) return null;
        if (source != client && source != client.world && source != client.player && source != client.interactionManager) return null;
        Recorder recorder = ACTIVE.get(client.player.networkHandler.getConnection());
        return FAILURES.containsKey(recorder) ? null : recorder;
    }

    public static void sampleVisible(MinecraftClient client) {
        Recorder recorder = local(client);
        if (recorder == null || recorder.isPaused()) return;
        try {
            recorder.trackPartialPosition(client.player, client.getRenderTickCounter().getTickProgress(true));
        } catch (RuntimeException | LinkageError e) {
            failed(recorder, e);
        }
    }
}
