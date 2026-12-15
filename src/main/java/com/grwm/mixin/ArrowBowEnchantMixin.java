package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
public abstract class ArrowBowEnchantMixin {
    @Inject(method = "onHitEntity", at = @At("TAIL"))
    private void grwm$onArrowHitEntity(EntityHitResult hit, CallbackInfo ci) {
        AbstractArrow self = (AbstractArrow) (Object) this;
        if (!(self.level() instanceof ServerLevel serverLevel) || !GrwmMod.getConfig().fletching.enabled) {
            return;
        }
        Entity target = hit.getEntity();
        grwm$triggerLightning(self, serverLevel, target.position());

        int frostLvl = grwm$getTagLevel(self, "grwm_frost_");
        if (frostLvl > 0 && target instanceof LivingEntity living) {
            GrwmConfig.FletchingConfig cfg = GrwmMod.getConfig().fletching;
            int freezeTicks = cfg.frostTicksBase + (frostLvl * cfg.frostTicksPerLevel);
            living.setTicksFrozen(Math.max(living.getTicksFrozen(), freezeTicks));
            living.addEffect(new MobEffectInstance(
                    MobEffects.SLOWNESS,
                    cfg.frostSlownessDurationTicks + (frostLvl * 40),
                    Math.max(0, frostLvl - 1)
            ));
            serverLevel.sendParticles(
                    ParticleTypes.SNOWFLAKE,
                    living.getX(), living.getY() + living.getBbHeight() * 0.5, living.getZ(),
                    18, 0.4, 0.5, 0.4, 0.05
            );
        }
    }

    @Inject(method = "onHitBlock", at = @At("TAIL"))
    private void grwm$onArrowHitBlock(BlockHitResult hit, CallbackInfo ci) {
        AbstractArrow self = (AbstractArrow) (Object) this;
        if (!(self.level() instanceof ServerLevel serverLevel) || !GrwmMod.getConfig().fletching.enabled) {
            return;
        }
        grwm$triggerLightning(self, serverLevel, hit.getLocation());
    }

    @Unique
    private void grwm$triggerLightning(AbstractArrow arrow, ServerLevel level, Vec3 pos) {
        int lvl = grwm$getTagLevel(arrow, "grwm_lightning_");
        if (lvl <= 0) return;

        // Prevent double-striking on same arrow
        arrow.removeTag("grwm_lightning_" + lvl);

        GrwmConfig.FletchingConfig cfg = GrwmMod.getConfig().fletching;
        double chance = lvl >= 2 ? cfg.lightningChanceLevel2 : cfg.lightningChanceLevel1;
        if (level.getRandom().nextDouble() <= chance) {
            LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
            if (bolt != null) {
                bolt.setPos(pos.x, pos.y, pos.z);
                level.addFreshEntity(bolt);
            }
        }
    }

    @Unique
    private static int grwm$getTagLevel(AbstractArrow arrow, String prefix) {
        for (String tag : arrow.entityTags()) {
            if (tag.startsWith(prefix)) {
                try {
                    return Integer.parseInt(tag.substring(prefix.length()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }
}
