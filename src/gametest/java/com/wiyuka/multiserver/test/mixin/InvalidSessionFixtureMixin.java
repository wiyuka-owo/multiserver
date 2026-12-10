package com.wiyuka.multiserver.test.mixin;

import com.mojang.authlib.exceptions.InvalidCredentialsException;
import com.wiyuka.multiserver.test.SettingsRecoveryTest;
import net.minecraft.client.network.ClientLoginNetworkHandler;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLoginNetworkHandler.class)
abstract class InvalidSessionFixtureMixin {
    @Shadow @Final private ServerInfo serverInfo;

    // Throw inside vanilla's existing try/catch, before it looks up ANY credentials.
    // Only the ephemeral loopback authentication-rejection fixture can take this branch.
    @Inject(method = "joinServerSession", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/MinecraftClient;getApiServices()Lnet/minecraft/util/ApiServices;"))
    private void test$rejectLocalFixture(CallbackInfoReturnable<Text> cir) throws InvalidCredentialsException {
        if (serverInfo != null && serverInfo.address.equals(SettingsRecoveryTest.rejectionAddress)) {
            throw new InvalidCredentialsException("Integration test: expired session");
        }
    }
}
