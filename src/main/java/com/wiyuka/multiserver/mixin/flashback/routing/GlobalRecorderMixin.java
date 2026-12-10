package com.wiyuka.multiserver.mixin.flashback.routing;

import com.moulberry.flashback.Flashback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Flashback.class, remap = false)
abstract class GlobalRecorderMixin {
    // Includes auto-start after login and the single-recorder commands/UI. The singleton would ingest
    // every connection and run another endTick/finish on leaving any world. Never create that writer.
    @Inject(method = "startRecordingReplay()V", at = @At("HEAD"), cancellable = true)
    private static void multiserver$managedInstead(CallbackInfo ci) { ci.cancel(); }
}
