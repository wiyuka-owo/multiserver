package com.wiyuka.multiserver.test.mixin;

import com.wiyuka.multiserver.test.PackPresentationProbe;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Overlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class PackSplashObserverMixin {
    @Inject(method = "setOverlay", at = @At("HEAD"))
    private void multiserver$observeSplash(Overlay overlay, CallbackInfo ci) { PackPresentationProbe.installed(overlay); }
}
