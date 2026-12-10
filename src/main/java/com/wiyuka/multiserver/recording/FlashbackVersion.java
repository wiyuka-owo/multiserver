package com.wiyuka.multiserver.recording;

import net.fabricmc.loader.api.FabricLoader;

public final class FlashbackVersion {
    private FlashbackVersion() {}
    public static boolean supported() {
        var loader = FabricLoader.getInstance();
        return loader.getModContainer("flashback")
                .map(mod -> "0.39.10".equals(mod.getMetadata().getVersion().getFriendlyString())).orElse(false);
    }
}
