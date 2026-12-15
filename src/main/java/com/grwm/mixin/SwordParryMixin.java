package com.grwm.mixin;

import com.grwm.enchants.SwordEnchantManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.SwingAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public abstract class SwordParryMixin {
    @Inject(method = "swing(Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/item/component/SwingAnimation;Z)Z", at = @At("HEAD"))
    private void grwm$onSwordSwingParry(InteractionHand hand, SwingAnimation animation, boolean sendToSelf, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerPlayer sp && hand == InteractionHand.MAIN_HAND) {
            SwordEnchantManager.triggerParryWindow(sp);
        }
    }
}
