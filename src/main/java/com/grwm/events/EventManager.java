package com.grwm.events;

import com.grwm.GrwmMod;
import com.grwm.boss.LeviathanItems;
import com.grwm.config.GrwmConfig;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Manages global world events:
 * 1. Blood Moon (rare night with buffed mobs, 2x XP, no sleeping, red BossBar)
 * 2. Meteor Drop (periodic meteorite crater with loot chest and guardians, coords announced in chat)
 */
public final class EventManager {
    private static volatile boolean bloodMoonActive = false;
    private static ServerBossEvent bloodMoonBar;
    private static long lastCheckedDay = -1L;
    private static long meteorCooldownTicks = 0L;

    private EventManager() {
    }

    public static boolean isBloodMoonActive() {
        return bloodMoonActive;
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stopBloodMoon(server, false));

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (bloodMoonActive && bloodMoonBar != null) {
                bloodMoonBar.addPlayer(handler.player);
            }
        });

        EntitySleepEvents.ALLOW_SLEEPING.register((player, sleepingPos) -> {
            if (bloodMoonActive && player instanceof ServerPlayer sp) {
                sp.sendSystemMessage(TextFormatter.format("&cНельзя спать во время Кровавой луны!"));
                return Player.BedSleepingProblem.OTHER_PROBLEM;
            }
            return null;
        });

        ServerTickEvents.END_SERVER_TICK.register(EventManager::onServerTick);
    }

    private static void onServerTick(MinecraftServer server) {
        GrwmConfig.EventsConfig cfg = GrwmMod.getConfig().events;
        if (!cfg.enabled) {
            if (bloodMoonActive) stopBloodMoon(server, false);
            return;
        }

        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) return;

        // 1. Blood Moon lifecycle
        if (cfg.bloodMoonEnabled) {
            long fullTime = getOverworldTime(overworld);
            long dayIndex = fullTime / 24000L;
            long timeOfDay = fullTime % 24000L;

            if (!bloodMoonActive && timeOfDay >= 13000 && timeOfDay < 13060 && dayIndex != lastCheckedDay) {
                lastCheckedDay = dayIndex;
                if (!server.getPlayerList().getPlayers().isEmpty()
                        && ThreadLocalRandom.current().nextDouble() < cfg.bloodMoonChance) {
                    startBloodMoon(server, false);
                }
            }

            if (bloodMoonActive) {
                if (timeOfDay >= 23500 || timeOfDay < 12500) {
                    stopBloodMoon(server, true);
                } else if (bloodMoonBar != null) {
                    float progress = 1.0f - Math.max(0.0f, Math.min(1.0f, (timeOfDay - 13000.0f) / 10500.0f));
                    bloodMoonBar.setProgress(progress);
                    if (server.getTickCount() % 40 == 0) {
                        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                            bloodMoonBar.addPlayer(p);
                        }
                    }
                }
            }
        }

        // 2. Periodic Meteor Drop
        if (cfg.meteorEnabled && cfg.meteorIntervalMinutes > 0) {
            long intervalTicks = cfg.meteorIntervalMinutes * 60L * 20L;
            if (meteorCooldownTicks <= 0) {
                meteorCooldownTicks = intervalTicks;
            }
            meteorCooldownTicks--;
            if (meteorCooldownTicks <= 0) {
                meteorCooldownTicks = intervalTicks;
                if (server.getPlayerList().getPlayerCount() >= cfg.meteorMinOnlinePlayers) {
                    spawnMeteor(server);
                }
            }
        }
    }

    public static void startBloodMoon(MinecraftServer server, boolean forceNight) {
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) return;

        if (forceNight) {
            long fullTime = getOverworldTime(overworld);
            long timeOfDay = fullTime % 24000L;
            if (timeOfDay < 13000 || timeOfDay >= 23000) {
                long nextNight = (fullTime - timeOfDay) + 13000L;
                if (nextNight < fullTime) nextNight += 24000L;
                setOverworldTime(overworld, nextNight);
            }
            lastCheckedDay = getOverworldTime(overworld) / 24000L;
        }

        bloodMoonActive = true;
        if (bloodMoonBar != null) {
            bloodMoonBar.removeAllPlayers();
        }
        bloodMoonBar = new ServerBossEvent(
                UUID.randomUUID(),
                TextFormatter.formatNoItalic("&4&lКровавая луна &7— мобы усилены, x2 опыт"),
                BossEvent.BossBarColor.RED,
                BossEvent.BossBarOverlay.NOTCHED_10
        );
        bloodMoonBar.setDarkenScreen(true);
        bloodMoonBar.setProgress(1.0f);

        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            bloodMoonBar.addPlayer(p);
            p.sendSystemMessage(TextFormatter.format("&4&l[Ивент] &cВзошла Кровавая луна! Мобы стали опаснее, сон недоступен, опыт увеличен вдвое!"));
            overworld.playSound(null, p.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.AMBIENT, 0.7f, 0.6f);
        }
    }

    public static void stopBloodMoon(MinecraftServer server, boolean announce) {
        if (!bloodMoonActive) return;
        bloodMoonActive = false;
        if (bloodMoonBar != null) {
            bloodMoonBar.removeAllPlayers();
            bloodMoonBar = null;
        }
        if (announce && server != null) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                p.sendSystemMessage(TextFormatter.format("&e&l[Ивент] &aКровавая луна отступила. Наступает рассвет."));
            }
        }
    }

    public static BlockPos spawnMeteor(MinecraftServer server) {
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) return null;

        GrwmConfig.EventsConfig cfg = GrwmMod.getConfig().events;
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int centerX = 0;
        int centerZ = 0;
        List<ServerPlayer> overworldPlayers = overworld.players().stream()
                .filter(p -> !p.isSpectator())
                .toList();

        int x;
        int z;
        if (!overworldPlayers.isEmpty()) {
            ServerPlayer anchor = overworldPlayers.get(rng.nextInt(overworldPlayers.size()));
            double angle = rng.nextDouble() * Math.PI * 2.0;
            double dist = 120.0 + rng.nextDouble() * 180.0;
            x = (int) Math.round(anchor.getX() + Math.cos(angle) * dist);
            z = (int) Math.round(anchor.getZ() + Math.sin(angle) * dist);
        } else {
            int maxDist = Math.max(200, cfg.meteorMaxDistanceFromSpawn);
            double angle = rng.nextDouble() * Math.PI * 2.0;
            double dist = 100.0 + rng.nextDouble() * (maxDist - 100.0);
            x = centerX + (int) Math.round(Math.cos(angle) * dist);
            z = centerZ + (int) Math.round(Math.sin(angle) * dist);
        }

        // Ensure chunk is loaded and find surface height
        overworld.getChunk(x >> 4, z >> 4);
        int y = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (y < overworld.getMinY() + 5) {
            y = 70;
        }
        BlockPos impact = new BlockPos(x, y, z);

        // Carve small meteor crater (radius 3)
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double distSq = dx * dx + dz * dz;
                if (distSq > 10.0) continue;
                for (int dy = 1; dy <= 3; dy++) {
                    BlockPos above = impact.offset(dx, dy, dz);
                    if (!overworld.getBlockState(above).isAir()) {
                        overworld.setBlock(above, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
                BlockPos floor = impact.offset(dx, -1, dz);
                if (distSq <= 2.5) {
                    overworld.setBlock(floor, Blocks.MAGMA_BLOCK.defaultBlockState(), 3);
                } else if (distSq <= 6.5) {
                    overworld.setBlock(floor, rng.nextBoolean() ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.CRYING_OBSIDIAN.defaultBlockState(), 3);
                } else {
                    overworld.setBlock(floor, Blocks.BLACKSTONE.defaultBlockState(), 3);
                }
            }
        }

        // Place treasure chest in the center
        overworld.setBlock(impact, Blocks.CHEST.defaultBlockState(), 3);
        BlockEntity be = overworld.getBlockEntity(impact);
        if (be instanceof ChestBlockEntity chest) {
            fillMeteorLoot(overworld, chest);
        }

        // Spawn 4 guardians around crater
        spawnMeteorGuardian(overworld, impact.offset(2, 1, 0), true);
        spawnMeteorGuardian(overworld, impact.offset(-2, 1, 0), true);
        spawnMeteorGuardian(overworld, impact.offset(0, 1, 2), false);
        spawnMeteorGuardian(overworld, impact.offset(0, 1, -2), false);

        overworld.sendParticles(ParticleTypes.EXPLOSION_EMITTER, x + 0.5, y + 1.0, z + 0.5, 4, 1.5, 1.0, 1.5, 0.05);
        overworld.sendParticles(ParticleTypes.FLAME, x + 0.5, y + 1.0, z + 0.5, 60, 2.5, 1.5, 2.5, 0.08);
        overworld.playSound(null, impact, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 2.0f, 0.7f);

        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.sendSystemMessage(TextFormatter.format(
                    "&#F97316&l[Метеорит] &fУпал метеорит с редким лутом на координатах: &#FACC15X: " + x + ", Y: " + y + ", Z: " + z));
        }

        return impact;
    }

    private static void fillMeteorLoot(ServerLevel level, ChestBlockEntity chest) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        chest.setItem(11, new ItemStack(Items.DIAMOND, rng.nextInt(4, 10)));
        chest.setItem(12, new ItemStack(Items.GOLD_INGOT, rng.nextInt(8, 18)));
        chest.setItem(13, new ItemStack(Items.NETHERITE_SCRAP, rng.nextInt(1, 3)));
        chest.setItem(14, new ItemStack(Items.GOLDEN_APPLE, rng.nextInt(2, 5)));
        chest.setItem(15, new ItemStack(Items.EXPERIENCE_BOTTLE, rng.nextInt(8, 16)));

        if (GrwmMod.getConfig().ancientEnchants.enabled) {
            var all = AncientEnchantments.ALL;
            var picked = all.get(rng.nextInt(all.size()));
            chest.setItem(4, AncientEnchantments.createAncientBook(level.registryAccess(), picked.key(), 1));
        }
        if (GrwmMod.getConfig().bosses.enabled && rng.nextDouble() < 0.45) {
            chest.setItem(22, LeviathanItems.createScale(1));
        }
    }

    private static void spawnMeteorGuardian(ServerLevel level, BlockPos pos, boolean zombie) {
        Monster mob = zombie
                ? EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT)
                : EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
        if (mob == null) return;
        mob.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);
        mob.setCustomName(TextFormatter.formatNoItalic("&#F97316Страж метеорита"));
        mob.setCustomNameVisible(true);
        mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
    }

    private static Optional<Holder.Reference<WorldClock>> overworldClock(ServerLevel overworld) {
        return overworld.registryAccess().lookup(Registries.WORLD_CLOCK)
                .flatMap(reg -> reg.get(WorldClocks.OVERWORLD));
    }

    private static long getOverworldTime(ServerLevel overworld) {
        return overworldClock(overworld)
                .map(c -> overworld.clockManager().getInstance(c).totalTicks())
                .orElse(0L);
    }

    private static void setOverworldTime(ServerLevel overworld, long ticks) {
        overworldClock(overworld).ifPresent(c -> overworld.clockManager().setTotalTicks(c, ticks));
    }
}
