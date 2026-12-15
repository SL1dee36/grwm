package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.boss.LeviathanItems;
import com.grwm.config.GrwmConfig;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class LeviathanArmorMixin {
    @ModifyVariable(
            method = "actuallyHurt",
            at = @At("HEAD"),
            argsOnly = true
    )
    private float grwm$applyLeviathanArmorEffects(float damageAmount, ServerLevel level, DamageSource source) {
        GrwmConfig.BossesConfig cfg = GrwmMod.getConfig().bosses;
        if (!cfg.enabled || damageAmount <= 0.0f) {
            return damageAmount;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        double armorPoints = LeviathanItems.getUpgradedArmorPoints(self);
        if (armorPoints <= 0.0) {
            return damageAmount;
        }

        // 1. 1.2% damage resistance to ALL damage per upgraded armor point (capped at 75% for safety)
        double resist = Math.min(0.75, armorPoints * cfg.leviathanArmorResistPerPoint);
        float reduced = (float) (damageAmount * (1.0 - resist));

        // 2. 1.5% chance per upgraded armor point: Slowness 10s + Thorns damage to attacker
        if (source.getEntity() instanceof LivingEntity attacker && attacker != self) {
            double procChance = Math.min(0.85, armorPoints * cfg.leviathanArmorProcPerPoint);
            if (level.getRandom().nextDouble() <= procChance) {
                attacker.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, cfg.leviathanSlownessTicks, 1));
                attacker.hurtServer(level, level.damageSources().thorns(self), cfg.leviathanThornsDamage);
                level.playSound(null, self.blockPosition(), SoundEvents.GUARDIAN_HURT, SoundSource.PLAYERS, 0.5f, 1.4f);
                level.sendParticles(ParticleTypes.BUBBLE_POP, attacker.getX(), attacker.getY() + 1.0, attacker.getZ(), 10, 0.3, 0.4, 0.3, 0.05);
            }
        }

        return reduced;
    }
}
