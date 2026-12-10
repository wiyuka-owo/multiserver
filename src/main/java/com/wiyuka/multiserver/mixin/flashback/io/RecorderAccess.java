package com.wiyuka.multiserver.mixin.flashback.io;

import com.moulberry.flashback.io.AsyncReplaySaver;
import com.moulberry.flashback.record.Recorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Recorder.class, remap = false)
public interface RecorderAccess {
    @Accessor("asyncReplaySaver") AsyncReplaySaver multiserver$saver();
    @Accessor("hasTakenScreenshot") boolean multiserver$tookScreenshot();
    @Accessor("hasTakenScreenshot") void multiserver$setTookScreenshot(boolean value);
}
