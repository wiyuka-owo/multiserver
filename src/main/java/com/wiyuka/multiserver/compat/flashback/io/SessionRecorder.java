package com.wiyuka.multiserver.compat.flashback.io;

import com.moulberry.flashback.record.Recorder;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;

/** Adds ordinary vanilla metadata to the archive only. No live player or socket is modified. */
public final class SessionRecorder extends Recorder {
    private final MinecraftClient client;
    private final ClientConnection connection;
    private final OwnerModelParts appearance;
    private ClientPlayerEntity lastPlayer;
    private byte lastMask;

    SessionRecorder(MinecraftClient client, ClientConnection connection, OwnerModelParts appearance) {
        super(client.player.getRegistryManager());
        this.client = client;
        this.connection = connection;
        this.appearance = appearance;
    }

    @Override public void writeCustomSnapshot(Consumer<Packet<? super ClientPlayPacketListener>> packets) {
        super.writeCustomSnapshot(packets);
        var player = currentPlayer();
        if (player == null) return;
        lastPlayer = player;
        lastMask = appearance.get(player);
        // Every seekable keyframe must stand alone, even when all layers are off.
        packets.accept(OwnerModelParts.packet(player, lastMask));
    }

    public void appendAppearanceChange(List<Packet<? super ClientPlayPacketListener>> packets) {
        var player = currentPlayer();
        if (player == null) return;
        byte mask = appearance.get(player);
        boolean needsPacket = player != lastPlayer || mask != lastMask;
        // Flashback sometimes already emitted the same change as vanilla self metadata.
        var key = PlayerLikeEntity.PLAYER_MODE_CUSTOMIZATION_ID;
        for (var p : packets) {
            if (p instanceof EntityTrackerUpdateS2CPacket data && data.id() == player.getId()) {
                for (var entry : data.trackedValues()) {
                    if (entry.id() == key.id() && entry.handler() == key.dataType())
                        needsPacket = !Byte.valueOf(mask).equals(entry.value());
                }
            }
        }
        if (needsPacket) packets.add(OwnerModelParts.packet(player, mask));
        lastPlayer = player;
        lastMask = mask;
    }

    private ClientPlayerEntity currentPlayer() {
        var player = client.player;
        return player != null && player.networkHandler.getConnection() == connection ? player : null;
    }
}
