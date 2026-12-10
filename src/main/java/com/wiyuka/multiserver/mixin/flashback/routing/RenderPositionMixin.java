package com.wiyuka.multiserver.mixin.flashback.routing;

import com.wiyuka.multiserver.compat.flashback.routing.FlashbackRoutes;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class RenderPositionMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void multiserver$sampleVisiblePlayer(boolean tick, CallbackInfo ci) {
        FlashbackRoutes.sampleVisible((MinecraftClient) (Object) this);
    }
}
