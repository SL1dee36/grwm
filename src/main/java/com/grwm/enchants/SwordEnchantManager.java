package com.grwm.enchants;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.hurtingprojectile.Fireball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sword Ancient Enchantments:
 * - Vampirism (grwm:vampirism): restores hunger + grants Speed I (3s) on kill
 * - Parry (grwm:parry): swinging sword deflects incoming arrows/tridents/fireballs within 0.3s window
 * - Reaper (grwm:reaper): 5% mob head drop + 25% bonus XP when Looting is absent
 */
public final class SwordEnchantManager {
    private static final Map<UUID, Integer> PARRY_WINDOWS = new ConcurrentHashMap<>();

    private SwordEnchantManager() {
    }

    public static void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            GrwmConfig.AncientEnchantsConfig cfg = GrwmMod.getConfig().ancientEnchants;
            if (!cfg.enabled || !(entity.level() instanceof ServerLevel level)) return;
            if (!(damageSource.getEntity() instanceof ServerPlayer killer)) return;

            ItemStack sword = killer.getMainHandItem();
            var regs = level.registryAccess();

            // 1. Vampirism: restore 1.5 hunger + Speed I for 3s
            if (AncientEnchantments.getLevel(sword, regs, AncientEnchantments.VAMPIRISM) > 0) {
                killer.getFoodData().eat(2, 0.5f);
                killer.addEffect(new MobEffectInstance(MobEffects.SPEED, 60, 0));
                level.sendParticles(ParticleTypes.CRIMSON_SPORE, entity.getX(), entity.getY() + 0.8, entity.getZ(), 10, 0.3, 0.4, 0.3, 0.02);
            }

            // 2. Reaper: 5% mob head drop + 25% bonus XP (only when Looting is NOT present)
            if (AncientEnchantments.getLevel(sword, regs, AncientEnchantments.REAPER) > 0
                    && AncientEnchantments.getLevel(sword, regs, Enchantments.LOOTING) <= 0) {
                ItemStack headDrop = ItemStack.EMPTY;
                if (entity instanceof Zombie) headDrop = new ItemStack(Items.ZOMBIE_HEAD);
                else if (entity instanceof Skeleton) headDrop = new ItemStack(Items.SKELETON_SKULL);
                else if (entity instanceof Creeper) headDrop = new ItemStack(Items.CREEPER_HEAD);

                if (!headDrop.isEmpty() && level.getRandom().nextDouble() <= cfg.reaperHeadChance) {
                    level.addFreshEntity(new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(), headDrop));
                    level.playSound(null, entity.blockPosition(), SoundEvents.WITHER_AMBIENT, SoundSource.HOSTILE, 0.4f, 1.6f);
                }

                // +25% bonus XP
                int baseXp = Math.max(4, entity.getExperienceReward(level, killer));
                int bonusXp = Math.max(1, (int) Math.round(baseXp * (cfg.reaperXpMultiplier - 1.0)));
                ExperienceOrb.award(level, entity.position(), bonusXp);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (PARRY_WINDOWS.isEmpty()) return;
            Iterator<Map.Entry<UUID, Integer>> it = PARRY_WINDOWS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Integer> entry = it.next();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                int left = entry.getValue() - 1;

                if (player == null || !player.isAlive() || left <= 0) {
                    it.remove();
                    continue;
                }

                if (tryDeflectProjectile(player)) {
                    it.remove();
                } else {
                    entry.setValue(left);
                }
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                PARRY_WINDOWS.remove(handler.getPlayer().getUUID()));
    }

    public static void triggerParryWindow(ServerPlayer player) {
        GrwmConfig.AncientEnchantsConfig cfg = GrwmMod.getConfig().ancientEnchants;
        if (!cfg.enabled) return;
        ItemStack sword = player.getMainHandItem();
        if (AncientEnchantments.getLevel(sword, player.registryAccess(), AncientEnchantments.PARRY) <= 0) {
            return;
        }
        // Check immediately on the swing tick, otherwise hold window for ~0.3s (6 ticks)
        if (!tryDeflectProjectile(player)) {
            PARRY_WINDOWS.put(player.getUUID(), cfg.parryWindowTicks);
        }
    }

    private static boolean tryDeflectProjectile(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        ItemStack sword = player.getMainHandItem();
        if (AncientEnchantments.getLevel(sword, level.registryAccess(), AncientEnchantments.PARRY) <= 0) {
            return false;
        }

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 center = eye.add(look.scale(1.8));
        AABB box = new AABB(center.x - 2.2, center.y - 2.0, center.z - 2.2,
                center.x + 2.2, center.y + 2.0, center.z + 2.2);

        List<Projectile> projectiles = level.getEntitiesOfClass(Projectile.class, box, proj -> {
            if (!proj.isAlive()) return false;
            if (!(proj instanceof AbstractArrow || proj instanceof ThrownTrident || proj instanceof Fireball)) return false;
            if (proj.getOwner() != null && proj.getOwner().getUUID().equals(player.getUUID())) return false;
            return proj.getDeltaMovement().lengthSqr() > 0.02;
        });

        if (projectiles.isEmpty()) {
            return false;
        }

        Projectile proj = projectiles.get(0);
        double speed = Math.max(1.2, proj.getDeltaMovement().length() * 1.4);
        proj.setOwner(player);
        proj.setDeltaMovement(look.scale(speed));
        proj.needsSync = true;

        if (!player.getAbilities().instabuild) {
            sword.hurtAndBreak(3, player, EquipmentSlot.MAINHAND);
        }

        level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK.value(), SoundSource.PLAYERS, 1.0f, 1.4f);
        level.sendParticles(ParticleTypes.SWEEP_ATTACK, center.x, center.y, center.z, 1, 0, 0, 0, 0);
        return true;
    }
}
