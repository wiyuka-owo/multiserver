package com.wiyuka.multiserver.mixin.flashback.routing;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;

/** Late marker: the plugin redirects only the merged Flashback local effects callbacks. */
@Mixin(value = {ClientWorld.class, ClientPlayerEntity.class, ClientPlayerInteractionManager.class}, priority = 800)
abstract class LocalEffectsMixin {}
