package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.fletching.BowEnchantments;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
        if (!(shooter.level() instanceof ServerLevel serverLevel) || !GrwmMod.getConfig().fletching.enabled) {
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

        int lightningLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.LIGHTNING);
        if (lightningLvl > 0) {
            projectile.addTag("grwm_lightning_" + lightningLvl);
        }

        int frostLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.FROST_ASPECT);
        if (frostLvl > 0) {
            projectile.addTag("grwm_frost_" + frostLvl);
        }

        // Vertical Triple Shot: spawn 2 extra arrows vertically (-6 deg up and +6 deg down)
        int tripleLvl = BowEnchantments.getLevel(bow, registries, BowEnchantments.TRIPLE_SHOT);
        if (tripleLvl > 0 && index == 0 && projectile instanceof AbstractArrow baseArrow) {
            float[] pitchOffsets = {-6.0f, 6.0f};
            for (float pitchOffset : pitchOffsets) {
                Arrow extra = new Arrow(serverLevel, shooter, new ItemStack(Items.ARROW), bow);
                extra.setCritArrow(baseArrow.isCritArrow());
                extra.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
                if (baseArrow.isOnFire()) {
                    extra.igniteForSeconds(100);
                }
                if (frostLvl > 0) {
                    extra.addTag("grwm_frost_" + frostLvl);
                }
                extra.shootFromRotation(shooter, shooter.getXRot() + pitchOffset, shooter.getYRot(), 0.0f, velocity, inaccuracy);
                serverLevel.addFreshEntity(extra);
            }
        }
    }
}
