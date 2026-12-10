package com.wiyuka.multiserver.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wiyuka.multiserver.MultiServerClient;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.network.PacketApplyBatcher$Entry")
abstract class PacketEntryMixin {
    @WrapOperation(method = "apply", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/packet/Packet;apply(Lnet/minecraft/network/listener/PacketListener;)V"))
    private void multiserver$applyInSession(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        MultiServerClient.manager().applyPacket(packet, listener, () -> original.call(packet, listener));
    }
}
