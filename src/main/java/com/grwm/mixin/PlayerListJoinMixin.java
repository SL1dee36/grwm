package com.grwm.mixin;

import com.grwm.feature.MessagesManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerList.class)
public abstract class PlayerListJoinMixin {
    @WrapOperation(
            method = "placeNewPlayer",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"
            )
    )
    private void grwm$customJoinMessage(
            PlayerList instance,
            Component message,
            boolean bypassHiddenChat,
            Operation<Void> original,
            Connection connection,
            ServerPlayer player,
            CommonListenerCookie cookie
    ) {
        original.call(instance, MessagesManager.formatJoin(player, message), bypassHiddenChat);
    }
}
