package com.grwm.boss;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.Vec3;

/**
 * Dynamic 128-block radius player-count scaling for vanilla bosses
 * (Ender Dragon, Wither, Warden, Elder Guardian).
 */
public final class BossManager {
    public static final String TAG_SCALED = "grwm_boss_scaled";

    private BossManager() {
    }

    public static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            GrwmConfig.BossesConfig cfg = GrwmMod.getConfig().bosses;
            if (!cfg.enabled || !(entity instanceof LivingEntity living)) return;
            if (living.entityTags().contains(TAG_SCALED)) return;

            if (living instanceof EnderDragon
                    || living instanceof WitherBoss
                    || living instanceof Warden
                    || living instanceof ElderGuardian) {
                int players = countPlayersInRadius(world, living.position(), cfg.playerScanRadius);
                scaleBossForPlayers(living, players, cfg);
                if (players > 1) {
                    broadcastNearby(world, living.position(), cfg.playerScanRadius,
                            "&e[Босс] &f" + living.getName().getString() + " &7усилен под &f" + players + " &7игроков в радиусе " + (int) cfg.playerScanRadius + " бл.");
                }
            }
        });
    }

    private static void scaleBossForPlayers(LivingEntity boss, int playerCount, GrwmConfig.BossesConfig cfg) {
        boss.addTag(TAG_SCALED);
        int extra = Math.max(0, playerCount - 1);
        if (extra <= 0) return;

        double hpMult = 1.0 + extra * cfg.healthScalePerExtraPlayer;
        double dmgMult = 1.0 + extra * cfg.damageScalePerExtraPlayer;

        AttributeInstance maxHp = boss.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp != null) {
            double newHp = Math.min(2048.0, maxHp.getBaseValue() * hpMult);
            maxHp.setBaseValue(newHp);
            boss.setHealth((float) newHp);
        }
        AttributeInstance atk = boss.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.setBaseValue(atk.getBaseValue() * dmgMult);
        }
    }

    public static int countPlayersInRadius(ServerLevel level, Vec3 center, double radius) {
        double r2 = radius * radius;
        int count = 0;
        for (ServerPlayer p : level.players()) {
            if (!p.isSpectator() && p.distanceToSqr(center) <= r2) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    private static void broadcastNearby(ServerLevel level, Vec3 center, double radius, String msg) {
        double r2 = radius * radius;
        var comp = TextFormatter.format(msg);
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(center) <= r2) {
                p.sendSystemMessage(comp);
            }
        }
    }

    private static void setAttr(LivingEntity e, Holder<Attribute> attr, double val) {
        AttributeInstance inst = e.getAttribute(attr);
        if (inst != null) inst.setBaseValue(val);
    }
}
