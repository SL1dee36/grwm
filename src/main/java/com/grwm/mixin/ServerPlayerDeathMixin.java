package com.grwm.mixin;

import com.grwm.feature.MessagesManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerDeathMixin {
    @WrapOperation(
            method = "die",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"
            )
    )
    private void grwm$customDeathMessage(
            PlayerList instance,
            Component message,
            boolean bypassHiddenChat,
            Operation<Void> original
    ) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        original.call(instance, MessagesManager.formatDeath(self, message), bypassHiddenChat);
    }
}
