package com.grwm.mixin;

import com.grwm.feature.MotdManager;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
public abstract class ServerMotdMixin {
    @Inject(method = "getStatus", at = @At("RETURN"), cancellable = true)
    private void grwm$applyCustomMotd(CallbackInfoReturnable<ServerStatus> cir) {
        ServerStatus original = cir.getReturnValue();
        if (original == null) {
            return;
        }
        Component customMotd = MotdManager.buildMotd();
        if (customMotd != null) {
            cir.setReturnValue(new ServerStatus(
                    customMotd,
                    original.players(),
                    original.version(),
                    original.favicon(),
                    original.enforcesSecureChat(),
                    original.contact()
            ));
        }
    }
}
