package com.wiyuka.multiserver.mixin;

import com.wiyuka.multiserver.MultiServerClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.ReloadableResourceManagerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ReloadableResourceManagerImpl.class)
abstract class ResourceReloadMixin {
    @Inject(method = "reload", at = @At("HEAD"))
    private void multiserver$preserveResources(CallbackInfoReturnable<?> cir) {
        var sessions = MultiServerClient.manager();
        var client = MinecraftClient.getInstance();
        if (sessions != null && client != null && (Object) this == client.getResourceManager()) {
            sessions.resourcePacks().cache().beforeReload();
        }
    }
}
