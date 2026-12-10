package com.wiyuka.multiserver.resource;

import com.wiyuka.multiserver.mixin.SodiumSpriteFinderInvoker;
import com.wiyuka.multiserver.recording.FlashbackVersion;
import com.wiyuka.multiserver.session.ServerSession;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.integrated.IntegratedServer;

public final class ResourceCompatibility {
    private static final boolean SODIUM_LOADED = FabricLoader.getInstance().isModLoaded("sodium");
    private static final boolean FLASHBACK_LOADED = FlashbackVersion.supported();

    public static boolean usesNativeReplayPacks(ServerSession owner, ServerSession visible) {
        return owner == visible && owner.localServer != null && FLASHBACK_LOADED && FlashbackPacks.owns(owner.localServer);
    }

    // The Flashback-only class reference is not resolved when the optional mod is absent.
    private static final class FlashbackPacks {
        static boolean owns(IntegratedServer owner) { return owner instanceof com.moulberry.flashback.playback.ReplayServer; }
    }

    public static void restored() {
        if (SODIUM_LOADED) {
            SodiumSpriteFinderInvoker.multiserver$resetBlockSprites();
            SodiumSpriteFinderInvoker.multiserver$resetItemSprites();
        }
    }

    private ResourceCompatibility() {}
}
