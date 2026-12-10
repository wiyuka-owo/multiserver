package com.wiyuka.multiserver.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wiyuka.multiserver.MultiServerClient;
import java.util.Set;
import net.minecraft.client.font.FontFilterType;
import net.minecraft.client.font.FontManager;
import net.minecraft.client.font.FontStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FontManager.class)
abstract class FontResourceMixin {
    @ModifyExpressionValue(method = {"setActiveFilters", "reload(Lnet/minecraft/client/font/FontManager$ProviderIndex;Lnet/minecraft/util/profiler/Profiler;)V"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/font/FontManager;getActiveFilters(Lnet/minecraft/client/option/GameOptions;)Ljava/util/Set;"))
    private Set<FontFilterType> multiserver$observeFontOptions(Set<FontFilterType> effective) {
        var manager = MultiServerClient.manager();
        if (manager != null) manager.resourcePacks().cache().observeFontFilters(effective);
        return effective;
    }

    @WrapOperation(method = "setActiveFilters", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/font/FontStorage;setActiveFilters(Ljava/util/Set;)V"))
    private void multiserver$protectOutgoingGlyphs(FontStorage storage, Set<FontFilterType> effective, Operation<Void> original) {
        // Some shader reloaders refresh the font manager before its own apply step. Those storages still
        // belong to the outgoing bank; the incoming storages get these filters when FontManager creates them.
        var manager = MultiServerClient.manager();
        if (manager == null || !manager.resourcePacks().cache().holdingOutgoingFonts()) original.call(storage, effective);
    }

    @Inject(method = "reload(Lnet/minecraft/client/font/FontManager$ProviderIndex;Lnet/minecraft/util/profiler/Profiler;)V", at = @At("HEAD"))
    private void multiserver$retainFonts(CallbackInfo ci) {
        var manager = MultiServerClient.manager();
        if (manager == null) return;
        var cache = manager.resourcePacks().cache();
        if (cache.isPreparing()) cache.detachFonts();
    }
}
