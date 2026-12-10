package com.wiyuka.multiserver.mixin.flashback.routing;

import com.wiyuka.multiserver.compat.flashback.routing.FlashbackRoutes;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wiyuka.multiserver.MultiServerClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ClientConnection.class)
abstract class ConnectionRouteMixin {
    @WrapMethod(method = "handlePacket")
    private static <T extends PacketListener> void multiserver$route(Packet<T> packet, PacketListener raw, Operation<Void> original) {
        if (!(raw instanceof ClientCommonNetworkHandler)) {
            original.call(packet, raw);
            return;
        }
        if (MinecraftClient.getInstance().isOnThread()) {
            MultiServerClient.manager().applyPacket(packet, raw, () -> original.call(packet, raw));
        } else {
            var generation = FlashbackRoutes.attached(raw);
            // A normal forceMainThread packet throws OffThreadException and is recorded only when applied.
            original.call(packet, raw);
            @SuppressWarnings("unchecked") T listener = (T) raw;
            FlashbackRoutes.recordNettyHandled(packet, listener, generation);
        }
    }
}
