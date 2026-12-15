package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ArmorStandItem;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ArmorStandItem.class)
public abstract class ArmorStandItemMixin {
    @Inject(method = "playSound", at = @At("HEAD"))
    private static void grwm$enableArmsOnPlace(Level level, ArmorStand armorStand, CallbackInfo ci) {
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        if (cfg.enabled && cfg.spawnWithArms) {
            armorStand.setShowArms(true);
        }
    }
}
