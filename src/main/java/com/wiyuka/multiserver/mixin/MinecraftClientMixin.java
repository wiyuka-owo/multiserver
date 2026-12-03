package com.wiyuka.multiserver.mixin;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.session.ConnectionAttempt;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.server.SaveLoader;
import net.minecraft.text.Text;
import net.minecraft.world.level.storage.LevelStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class MinecraftClientMixin {
    // Reserve the slot at the actual handoff, not HEAD: Fabric/other mods may defer
    // the launch and invoke this method again without having started a server.
    @Inject(method = "startIntegratedServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MinecraftClient;disconnectWithProgressScreen()V"), cancellable = true)
    private void multiserver$prepareLocalWorld(LevelStorage.Session storage, ResourcePackManager packs,
            SaveLoader loader, boolean newWorld, CallbackInfo ci) {
        if (!MultiServerClient.manager().prepareLocalWorld(loader.saveProperties().getLevelName())) {
            // Vanilla opened the save, but no server will take ownership of it.
            try {
                loader.close();
            } finally {
                storage.tryClose();
            }
            ci.cancel();
        }
    }

    @Inject(method = "startIntegratedServer", at = @At("RETURN"))
    private void multiserver$bindLocalWorld(CallbackInfo ci) {
        MultiServerClient.manager().bindLocalWorld(((MinecraftClientAccessor) this).multiserver$getIntegratedServerConnection());
    }

    @Inject(method = "disconnect(Lnet/minecraft/text/Text;)V", at = @At("HEAD"), cancellable = true)
    private void multiserver$disconnectSelectedSession(Text reason, CallbackInfo ci) {
        if (MultiServerClient.manager().disconnectSelected(reason)) ci.cancel();
    }

    @Inject(method = "handleInputEvents", at = @At("HEAD"), cancellable = true)
    private void multiserver$holdTransitionInput(CallbackInfo ci) {
        if (MultiServerClient.manager().animation().isGlitchActive()) ci.cancel();
    }

    @Inject(method = "setWorld(Lnet/minecraft/client/world/ClientWorld;Z)V", at = @At("HEAD"), cancellable = true)
    private void multiserver$keepVisibleRenderer(ClientWorld world, boolean stopSounds, CallbackInfo ci) {
        if (MultiServerClient.inBackground()) ci.cancel();
    }

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void multiserver$deferBackgroundScreen(Screen screen, CallbackInfo ci) {
        if (MultiServerClient.inBackground()) {
            ((MinecraftClient) (Object) this).currentScreen = screen;
            ci.cancel();
        } else if (((MinecraftClient) (Object) this).currentScreen instanceof ConnectionAttempt attempt
                && attempt.multiserver$isCancelled()) {
            attempt.multiserver$cancelSession();
        }
    }

    @Inject(method = "setScreenAndRender", at = @At("HEAD"), cancellable = true)
    private void multiserver$noBackgroundRender(Screen screen, CallbackInfo ci) {
        if (MultiServerClient.inBackground()) {
            ((MinecraftClient) (Object) this).currentScreen = screen;
            ci.cancel();
        }
    }

    @Inject(method = "onDisconnected", at = @At("HEAD"), cancellable = true)
    private void multiserver$keepForegroundResources(CallbackInfo ci) {
        if (MultiServerClient.inBackground()) ci.cancel();
    }
}
