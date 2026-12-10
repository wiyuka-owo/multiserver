package com.wiyuka.multiserver.mixin.flashback.io;

import com.moulberry.flashback.playback.ReplayServer;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.server.network.EntityTrackerEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityTrackerEntry.class)
abstract class ReplayPovTrackingMixin {
    @Shadow @Final private Entity entity;

    @Inject(method = "sendPackets", at = @At("TAIL"))
    private void multiserver$syncRecordedLayersToNewViewer(ServerPlayerEntity viewer,
            Consumer<Packet<ClientPlayPacketListener>> send, CallbackInfo ci) {
        if (!(entity instanceof ServerPlayerEntity actor) || actor.isRemoved()
                || !(viewer.getEntityWorld().getServer() instanceof ReplayServer replay)
                || actor.getId() != replay.getLocalPlayerId()) return;
        // After a seek Flashback can apply metadata before this viewer starts tracking. Its
        // writeUpdatedEntries does not refresh vanilla's cached spawn metadata; append the
        // actual POV byte *after* that cache in the same spawn bundle. Never infer old bits.
        var key = PlayerLikeEntity.PLAYER_MODE_CUSTOMIZATION_ID;
        send.accept(new EntityTrackerUpdateS2CPacket(actor.getId(),
                List.of(DataTracker.SerializedEntry.of(key, actor.getDataTracker().get(key)))));
    }
}
