package com.wiyuka.multiserver.mixin.flashback.routing;

import com.wiyuka.multiserver.compat.flashback.routing.FlashbackRoutes;

import com.wiyuka.multiserver.mixin.CommonHandlerAccessor;
import net.minecraft.client.network.ClientConfigurationNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientConfigurationNetworkHandler.class)
abstract class ConfigurationRouteMixin {
    @Inject(method = "onReady", at = @At("RETURN"))
    private void multiserver$updateOwnRegistry(CallbackInfo ci) {
        FlashbackRoutes.configurationFinished(((CommonHandlerAccessor) this).multiserver$getConnection());
    }
}
