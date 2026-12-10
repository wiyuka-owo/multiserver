package com.wiyuka.multiserver.compat.flashback.io;

import java.lang.ref.WeakReference;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;

/** Appearance of the POV player on one connection. A server can explicitly send zero, too. */
public final class OwnerModelParts {
    private final byte initialOptions;
    private WeakReference<ClientPlayerEntity> serverReportedFor = new WeakReference<>(null);

    public OwnerModelParts(MinecraftClient client) {
        initialOptions = (byte) client.options.getSyncedOptions().playerModelParts();
    }

    public void observe(ClientPlayerEntity player, EntityTrackerUpdateS2CPacket update) {
        if (player == null || update.id() != player.getId()) return;
        var key = PlayerLikeEntity.PLAYER_MODE_CUSTOMIZATION_ID;
        for (var entry : update.trackedValues()) {
            if (entry.id() == key.id() && entry.handler() == key.dataType()) {
                if (serverReportedFor.get() != player) serverReportedFor = new WeakReference<>(player);
                return;
            }
        }
    }

    byte get(ClientPlayerEntity player) {
        byte tracked = player.getDataTracker().get(PlayerLikeEntity.PLAYER_MODE_CUSTOMIZATION_ID);
        if (player == serverReportedFor.get() || tracked != 0) return tracked;
        // The local entity's tracker defaults to zero. Servers need not echo the owner's C2S
        // skin settings. Use what THIS play connection sent, not the foreground's current settings.
        var sent = player.networkHandler.syncedOptions;
        return sent != null ? (byte) sent.playerModelParts() : initialOptions;
    }

    static EntityTrackerUpdateS2CPacket packet(ClientPlayerEntity player, byte mask) {
        return new EntityTrackerUpdateS2CPacket(player.getId(),
                List.of(DataTracker.SerializedEntry.of(PlayerLikeEntity.PLAYER_MODE_CUSTOMIZATION_ID, mask)));
    }
}
