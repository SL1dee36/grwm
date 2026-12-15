package com.grwm.mixin;

import com.grwm.GrwmMod;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemFrame.class)
public abstract class ItemFrameRevealMixin {
    @Inject(method = "setItem(Lnet/minecraft/world/item/ItemStack;Z)V", at = @At("TAIL"))
    private void grwm$revealWhenEmptied(ItemStack stack, boolean updateNeighbours, CallbackInfo ci) {
        ItemFrame self = (ItemFrame) (Object) this;
        if (stack.isEmpty() && self.isInvisible() && GrwmMod.getConfig().itemFrame.revealWhenEmpty) {
            self.setInvisible(false);
        }
    }
}
