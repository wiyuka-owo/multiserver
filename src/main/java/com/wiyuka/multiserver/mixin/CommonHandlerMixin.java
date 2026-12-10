package com.wiyuka.multiserver.mixin;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.resource.ResourceCompatibility;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.client.session.telemetry.WorldSession;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.packet.s2c.common.ResourcePackRemoveS2CPacket;
import net.minecraft.network.packet.s2c.common.ResourcePackSendS2CPacket;
import net.minecraft.network.packet.s2c.common.ServerTransferS2CPacket;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonNetworkHandler.class)
abstract class CommonHandlerMixin {
    @Unique private static final String FORCE_MAIN_THREAD =
            "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V";

    @Shadow @Final protected ClientConnection connection;
    @Shadow @Final protected WorldSession worldSession;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void multiserver$bindConnection(CallbackInfo ci) {
        MultiServerClient.manager().bind(connection);
    }

    @Inject(method = "onDisconnected", at = @At("HEAD"), cancellable = true)
    private void multiserver$disconnectOnlyThisSession(DisconnectionInfo info, CallbackInfo ci) {
        if (MultiServerClient.manager().disconnected(connection, info.reason())) {
            worldSession.onUnload();
            ci.cancel();
        }
    }

    @Inject(method = "onResourcePackSend", at = @At(value = "INVOKE",
            target = FORCE_MAIN_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void multiserver$keepResourcePacksIsolated(ResourcePackSendS2CPacket packet, CallbackInfo ci) {
        var manager = MultiServerClient.manager();
        var session = manager.find(connection);
        if (session != null && !ResourceCompatibility.usesNativeReplayPacks(session, manager.selected())) {
            session.resourcePacks.receive(packet);
            ci.cancel();
        }
    }

    @Inject(method = "onResourcePackRemove", at = @At(value = "INVOKE",
            target = FORCE_MAIN_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void multiserver$removeOwnedResourcePacks(ResourcePackRemoveS2CPacket packet, CallbackInfo ci) {
        var manager = MultiServerClient.manager();
        var session = manager.find(connection);
        // Only the selected replay may remove from its native global loader. A hidden connection
        // (replay or otherwise) must never remove a pack from the world the user is currently viewing.
        if (session != null && !ResourceCompatibility.usesNativeReplayPacks(session, manager.selected())) {
            session.resourcePacks.remove(packet);
            ci.cancel();
        }
    }

    @Inject(method = "onServerTransfer", at = @At(value = "INVOKE",
            target = FORCE_MAIN_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void multiserver$backgroundTransfer(ServerTransferS2CPacket packet, CallbackInfo ci) {
        if (MultiServerClient.inBackground()) {
            connection.disconnect(Text.translatable("multiserver.background_transfer"));
            ci.cancel();
        }
    }
}
