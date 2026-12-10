package com.wiyuka.multiserver.mixin.flashback.io;

import com.wiyuka.multiserver.compat.flashback.io.ReplayCapture;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.moulberry.flashback.record.Recorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A paused singleplayer foreground (or its resource overlay) cannot pause a remote server's clock. */
@Mixin(value = Recorder.class, remap = false)
abstract class BackgroundClockMixin {
    @ModifyExpressionValue(method = "endTick", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/MinecraftClient;isPaused()Z", remap = true),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Overlay;pausesGame()Z", remap = true)
    }, remap = false)
    private boolean multiserver$onlyPauseOwner(boolean paused) {
        return paused && !ReplayCapture.tickingBackgroundNetwork((Recorder) (Object) this);
    }
}
