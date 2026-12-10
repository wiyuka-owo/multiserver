package com.wiyuka.multiserver.mixin;

import com.wiyuka.multiserver.MultiServerClient;
import net.minecraft.client.network.ClientLoginNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLoginNetworkHandler.class)
abstract class LoginHandlerMixin {
    @Shadow @Final private ClientConnection connection;
    @Unique private volatile boolean multiserver$invalidSession;

    // Set on the auth worker, only in vanilla's InvalidCredentialsException branch.
    // Never treat arbitrary disconnect text sent by a server as a request to log in.
    @Inject(method = "joinServerSession", at = @At(value = "CONSTANT",
            args = "stringValue=disconnect.loginFailedInfo.invalidSession"))
    private void multiserver$invalidCredentials(CallbackInfoReturnable<Text> cir) {
        multiserver$invalidSession = true;
    }

    @Inject(method = "onDisconnected", at = @At("HEAD"), cancellable = true)
    private void multiserver$ignoreCancelledAttempt(DisconnectionInfo info, CallbackInfo ci) {
        var manager = MultiServerClient.manager();
        if (manager.isRetired(connection)) ci.cancel();
        else manager.loginFailed(connection, info.reason(), multiserver$invalidSession);
    }
}
