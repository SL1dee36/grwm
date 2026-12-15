package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.fletching.BowEnchantments;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BowItem.class)
public abstract class BowAccuracyMixin {
    @Inject(method = "shootProjectile", at = @At("TAIL"))
    private void grwm$applyBowEnchantmentsToArrow(
            LivingEntity shooter,
            Projectile projectile,
            int index,
            float velocity,
            float inaccuracy,
            float angle,
            LivingEntity target,
            CallbackInfo ci
    ) {
        if (shooter.level().isClientSide() || !GrwmMod.getConfig().fletching.enabled) {
            return;
        }

        ItemStack bow = shooter.getUseItem();
        if (bow.isEmpty() || !(bow.getItem() instanceof BowItem)) {
            bow = shooter.getMainHandItem();
        }
        if (bow.isEmpty() || !(bow.getItem() instanceof BowItem)) {
            bow = shooter.getOffhandItem();
        }
        if (bow.isEmpty() || !(bow.getItem() instanceof BowItem)) {
            return;
        }

        var registries = shooter.registryAccess();

        // Accuracy: remove spread & boost arrow speed
        int accuracyLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.ACCURACY);
        if (accuracyLvl > 0) {
            float boostedSpeed = velocity * (1.0f + accuracyLvl * GrwmMod.getConfig().fletching.accuracySpeedBonusPerLevel);
            projectile.shootFromRotation(shooter, shooter.getXRot(), shooter.getYRot() + angle, 0.0f, boostedSpeed, 0.0f);
        }

        // Tag arrow for Lightning and Frost Aspect on-hit effects
        int lightningLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.LIGHTNING);
        if (lightningLvl > 0) {
            projectile.addTag("grwm_lightning_" + lightningLvl);
        }

        int frostLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.FROST_ASPECT);
        if (frostLvl > 0) {
            projectile.addTag("grwm_frost_" + frostLvl);
        }
    }
}
