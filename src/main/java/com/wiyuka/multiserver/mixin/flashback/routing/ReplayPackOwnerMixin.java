package com.wiyuka.multiserver.mixin.flashback.routing;

import com.moulberry.flashback.Flashback;
import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.mixin.CommonHandlerAccessor;
import com.wiyuka.multiserver.resource.ResourceCompatibility;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.network.NetworkThreadUtils;
import net.minecraft.network.packet.s2c.common.ResourcePackSendS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientCommonNetworkHandler.class, priority = 1100)
abstract class ReplayPackOwnerMixin {
    // Flashback 0.39.10's own HEAD hook unconditionally calls acceptAll() when the *global* replay
    // flag is true. It may only do that for the selected replay, never for a live/hidden server slot.
    @Inject(method = "onResourcePackSend", at = @At("HEAD"), cancellable = true)
    private void multiserver$protectSessionPackPolicy(ResourcePackSendS2CPacket packet, CallbackInfo ci) {
        if (!Flashback.isInReplay()) return;
        var handler = (ClientCommonNetworkHandler) (Object) this;
        NetworkThreadUtils.forceMainThread(packet, handler, MinecraftClient.getInstance().getPacketApplyBatcher());
        var manager = MultiServerClient.manager();
        var owner = manager.find(((CommonHandlerAccessor) this).multiserver$getConnection());
        if (owner != null && !ResourceCompatibility.usesNativeReplayPacks(owner, manager.selected())) {
            owner.resourcePacks.receive(packet);
            ci.cancel();
        }
    }
}
