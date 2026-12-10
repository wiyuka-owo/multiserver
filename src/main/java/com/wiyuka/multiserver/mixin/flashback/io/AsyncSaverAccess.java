package com.wiyuka.multiserver.mixin.flashback.io;

import com.moulberry.flashback.io.AsyncReplaySaver;
import java.nio.file.Path;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = AsyncReplaySaver.class, remap = false)
public interface AsyncSaverAccess {
    @Accessor("recordFolder") Path multiserver$folder();
}
