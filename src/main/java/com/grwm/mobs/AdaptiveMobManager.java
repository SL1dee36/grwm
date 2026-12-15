package com.grwm.mobs;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.events.EventManager;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Scales hostile mobs smoothly based on nearby player equipment power (0..100)
 * and spawns 4 Elite Mob variants with special combat behaviors and bonus drops.
 */
public final class AdaptiveMobManager {
    public static final String TAG_ADAPTED = "grwm_adapted";
    public static final String TAG_ELITE = "grwm_elite";
    public static final String TAG_BERSERKER = "grwm_elite_berserker";
    public static final String TAG_BERSERKER_ENRAGED = "grwm_berserk_enraged";
    public static final String TAG_FROST = "grwm_elite_frost";
    public static final String TAG_WEB = "grwm_elite_web";
    public static final String TAG_CHARGER = "grwm_elite_charger";

    private record TempWeb(ResourceKey<Level> dimension, BlockPos pos) {
    }

    private static final Map<TempWeb, Long> TEMP_WEBS = new ConcurrentHashMap<>();

    private AdaptiveMobManager() {
    }

    public static void register() {
        ServerEntityEvents.ENTITY_LOAD.register(AdaptiveMobManager::onEntityLoad);

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            Entity attacker = source.getEntity();

            // Frost Skeleton slows & chills target
            if (attacker != null && attacker.entityTags().contains(TAG_FROST)) {
                entity.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 80, 1));
                entity.setTicksFrozen(Math.max(entity.getTicksFrozen(), 140));
                level.sendParticles(ParticleTypes.SNOWFLAKE, entity.getX(), entity.getY() + 1.0, entity.getZ(), 10, 0.4, 0.5, 0.4, 0.02);
            }

            // Web Spider drops temporary cobweb at player's feet (auto-clears after 5s)
            if (attacker != null && attacker.entityTags().contains(TAG_WEB) && entity instanceof ServerPlayer) {
                BlockPos feet = entity.blockPosition();
                if (level.getBlockState(feet).isAir()) {
                    level.setBlock(feet, Blocks.COBWEB.defaultBlockState(), 3);
                    TEMP_WEBS.put(new TempWeb(level.dimension(), feet), level.getServer().getTickCount() + 100L);
                }
            }

            // Zombie Berserker enrages below 50% HP
            if (entity.entityTags().contains(TAG_BERSERKER)
                    && !entity.entityTags().contains(TAG_BERSERKER_ENRAGED)
                    && entity.getHealth() > 0 && entity.getHealth() <= entity.getMaxHealth() * 0.5f) {
                entity.addTag(TAG_BERSERKER_ENRAGED);
                entity.addEffect(new MobEffectInstance(MobEffects.SPEED, 400, 1));
                entity.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 400, 0));
                level.sendParticles(ParticleTypes.ANGRY_VILLAGER, entity.getX(), entity.getY() + 1.5, entity.getZ(), 12, 0.5, 0.5, 0.5, 0.05);
            }
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            GrwmConfig.MobsConfig cfg = GrwmMod.getConfig().mobs;

            if (entity.entityTags().contains(TAG_ELITE)) {
                ExperienceOrb.award(level, entity.position(), 25);

                double bookChance = cfg.eliteAncientBookChance;
                if (EventManager.isBloodMoonActive()) {
                    bookChance *= 2.0;
                }
                if (GrwmMod.getConfig().ancientEnchants.enabled && ThreadLocalRandom.current().nextDouble() < bookChance) {
                    var all = AncientEnchantments.ALL;
                    var picked = all.get(ThreadLocalRandom.current().nextInt(all.size()));
                    ItemStack book = AncientEnchantments.createAncientBook(level.registryAccess(), picked.key(), 1);
                    ItemEntity drop = new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(), book);
                    level.addFreshEntity(drop);
                }
            }

            // Extra XP during Blood Moon
            if (EventManager.isBloodMoonActive() && entity instanceof Monster) {
                double mult = GrwmMod.getConfig().events.bloodMoonXpMultiplier;
                if (mult > 1.0) {
                    int bonus = Math.max(4, (int) Math.round(6.0 * (mult - 1.0)));
                    ExperienceOrb.award(level, entity.position(), bonus);
                }
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(AdaptiveMobManager::onServerTick);
    }

    private static void onServerTick(MinecraftServer server) {
        if (TEMP_WEBS.isEmpty()) return;
        long now = server.getTickCount();
        Iterator<Map.Entry<TempWeb, Long>> it = TEMP_WEBS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<TempWeb, Long> entry = it.next();
            if (now >= entry.getValue()) {
                ServerLevel level = server.getLevel(entry.getKey().dimension());
                if (level != null && level.getBlockState(entry.getKey().pos()).is(Blocks.COBWEB)) {
                    level.setBlock(entry.getKey().pos(), Blocks.AIR.defaultBlockState(), 3);
                }
                it.remove();
            }
        }
    }

    private static void onEntityLoad(Entity entity, ServerLevel level) {
        GrwmConfig.MobsConfig cfg = GrwmMod.getConfig().mobs;
        if (!cfg.enabled) return;
        if (!(entity instanceof Monster monster)) return;
        if (entity instanceof EnderDragon || entity instanceof WitherBoss || entity instanceof Warden || entity instanceof ElderGuardian) {
            return;
        }
        if (entity.entityTags().contains(TAG_ADAPTED) || entity.entityTags().contains("grwm_leviathan")) {
            return;
        }

        entity.addTag(TAG_ADAPTED);

        int power = findNearestPlayerPower(level, entity);
        boolean bloodMoon = EventManager.isBloodMoonActive();

        double ratio = Math.max(0.0, Math.min(1.0, power / 100.0));
        double hpMult = 1.0 + ratio * cfg.maxHealthBonus + (bloodMoon ? 0.25 : 0.0);
        double dmgMult = 1.0 + ratio * cfg.maxDamageBonus + (bloodMoon ? 0.20 : 0.0);

        scaleAttribute(monster, Attributes.MAX_HEALTH, hpMult, true);
        scaleAttribute(monster, Attributes.ATTACK_DAMAGE, dmgMult, false);
        if (bloodMoon) {
            scaleAttribute(monster, Attributes.MOVEMENT_SPEED, 1.12, false);
        }

        // Elite Mob promotion
        double eliteChance = cfg.eliteSpawnChance * (bloodMoon ? 2.0 : 1.0);
        if (power >= cfg.eliteMinPlayerPower && ThreadLocalRandom.current().nextDouble() < eliteChance) {
            promoteToElite(monster);
        }
    }

    private static void promoteToElite(Monster mob) {
        if (mob instanceof Zombie) {
            mob.addTag(TAG_ELITE);
            mob.addTag(TAG_BERSERKER);
            mob.setCustomName(TextFormatter.formatNoItalic("&#EF4444&lЗомби-берсерк"));
            mob.setCustomNameVisible(true);
            scaleAttribute(mob, Attributes.MAX_HEALTH, 1.35, true);
            scaleAttribute(mob, Attributes.ATTACK_DAMAGE, 1.25, false);
            if (mob.getMainHandItem().isEmpty()) {
                mob.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            }
        } else if (mob instanceof Skeleton) {
            mob.addTag(TAG_ELITE);
            mob.addTag(TAG_FROST);
            mob.setCustomName(TextFormatter.formatNoItalic("&#38BDF8&lМорозный скелет"));
            mob.setCustomNameVisible(true);
            scaleAttribute(mob, Attributes.MAX_HEALTH, 1.30, true);
            mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        } else if (mob instanceof Spider) {
            mob.addTag(TAG_ELITE);
            mob.addTag(TAG_WEB);
            mob.setCustomName(TextFormatter.formatNoItalic("&#A855F7&lПаук-ловец"));
            mob.setCustomNameVisible(true);
            scaleAttribute(mob, Attributes.MAX_HEALTH, 1.30, true);
            scaleAttribute(mob, Attributes.MOVEMENT_SPEED, 1.15, false);
        } else if (mob instanceof Creeper) {
            mob.addTag(TAG_ELITE);
            mob.addTag(TAG_CHARGER);
            mob.setCustomName(TextFormatter.formatNoItalic("&#FACC15&lКрипер-штурмовик"));
            mob.setCustomNameVisible(true);
            scaleAttribute(mob, Attributes.MAX_HEALTH, 1.25, true);
            scaleAttribute(mob, Attributes.MOVEMENT_SPEED, 1.20, false);
        }
    }

    private static void scaleAttribute(LivingEntity entity, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr, double mult, boolean healToMax) {
        if (mult <= 1.001) return;
        AttributeInstance inst = entity.getAttribute(attr);
        if (inst == null) return;
        double base = inst.getBaseValue();
        inst.setBaseValue(base * mult);
        if (healToMax) {
            entity.setHealth((float) inst.getValue());
        }
    }

    private static int findNearestPlayerPower(ServerLevel level, Entity entity) {
        ServerPlayer nearest = null;
        double bestDistSq = 96.0 * 96.0;
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator() || p.isCreative()) continue;
            double d = p.distanceToSqr(entity);
            if (d < bestDistSq) {
                bestDistSq = d;
                nearest = p;
            }
        }
        return nearest != null ? computePlayerPower(nearest) : 0;
    }

    /**
     * Evaluates a player's gear power score from 0 to 100 based on armor value,
     * enchantments, and diamond/netherite material tier.
     */
    public static int computePlayerPower(ServerPlayer player) {
        int score = 0;

        // Armor points: up to 35 points
        score += Math.min(35, (int) Math.round(player.getArmorValue() * 1.75));

        int enchantTotal = 0;
        int tierBonus = 0;

        EquipmentSlot[] slots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND
        };
        for (EquipmentSlot slot : slots) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty()) continue;

            ItemEnchantments enchs = stack.get(DataComponents.ENCHANTMENTS);
            if (enchs != null) {
                for (var entry : enchs.entrySet()) {
                    enchantTotal += entry.getIntValue();
                }
            }

            String id = stack.getItem().toString();
            if (id.contains("netherite")) {
                tierBonus += 4;
            } else if (id.contains("diamond")) {
                tierBonus += 2;
            }
        }

        // Enchantment levels: up to 45 points
        score += Math.min(45, enchantTotal * 2);
        // Material tier: up to 20 points
        score += Math.min(20, tierBonus);

        return Math.max(0, Math.min(100, score));
    }
}
