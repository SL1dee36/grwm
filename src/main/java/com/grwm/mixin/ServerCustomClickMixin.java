package com.grwm.mixin;

import com.grwm.feature.ArmorStandDialogEditor;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ServerCustomClickMixin {
    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "handleCustomClickAction", at = @At("HEAD"), cancellable = true)
    private void grwm$handleDialogAction(ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
        if (!packet.id().getNamespace().equals("grwm")) {
            return;
        }
        if ((Object) this instanceof ServerGamePacketListenerImpl gameListener) {
            this.server.execute(() ->
                    ArmorStandDialogEditor.handleCustomClick(gameListener.player, packet.id(), packet.payload())
            );
            ci.cancel();
        }
    }
}
