package com.grwm.events;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.WeatherData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom server-side weather conditions using native particles, sounds, and effects:
 * - ACID_RAIN (damages helmet or deals light damage/poison under open sky)
 * - BLIZZARD (heavy snowflakes, wind, chills players without leather armor in cold biomes)
 * - SANDSTORM (sand dust particles, wind push, mild slowness in desert/badlands)
 * - METEOR_SHOWER (shooting stars at clear night, Luck + Night Vision under open sky)
 * - WINDSTORM (thunderstorm with strong wind gusts pushing players and mobs)
 */
public final class WeatherManager {
    public enum CustomWeather {
        NONE("Ясная погода", "&a"),
        ACID_RAIN("Кислотный дождь", "&a"),
        BLIZZARD("Метель", "&b"),
        SANDSTORM("Песчаная буря", "&6"),
        METEOR_SHOWER("Звездопад", "&e"),
        WINDSTORM("Штормовой ветер", "&7");

        public final String displayName;
        public final String color;

        CustomWeather(String displayName, String color) {
            this.displayName = displayName;
            this.color = color;
        }
    }

    private static final BlockParticleOption SAND_DUST =
            new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.SAND.defaultBlockState());

    private static volatile CustomWeather activeWeather = CustomWeather.NONE;
    private static boolean forcedGlobal = false;
    private static int remainingTicks = 0;
    private static int autoCheckCooldown = 20 * 60 * 5;
    private static double windDirX = 0.25;
    private static double windDirZ = 0.12;

    private WeatherManager() {
    }

    public static CustomWeather getActiveWeather() {
        return activeWeather;
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            activeWeather = CustomWeather.NONE;
            remainingTicks = 0;
            forcedGlobal = false;
        });

        ServerTickEvents.END_SERVER_TICK.register(WeatherManager::onTick);
    }

    public static void startWeather(MinecraftServer server, CustomWeather type, int durationSeconds, boolean forced) {
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) return;

        if (type == CustomWeather.NONE) {
            clearWeather(server, true);
            return;
        }

        activeWeather = type;
        forcedGlobal = forced;
        remainingTicks = Math.max(200, durationSeconds * 20);

        double angle = ThreadLocalRandom.current().nextDouble() * Math.PI * 2.0;
        windDirX = Math.cos(angle);
        windDirZ = Math.sin(angle);

        WeatherData wd = overworld.getWeatherData();
        switch (type) {
            case ACID_RAIN, BLIZZARD -> {
                wd.setClearWeatherTime(0);
                wd.setRaining(true);
                wd.setRainTime(remainingTicks);
                wd.setThundering(false);
            }
            case WINDSTORM -> {
                wd.setClearWeatherTime(0);
                wd.setRaining(true);
                wd.setRainTime(remainingTicks);
                wd.setThundering(true);
                wd.setThunderTime(remainingTicks);
            }
            case METEOR_SHOWER -> {
                wd.setRaining(false);
                wd.setThundering(false);
                wd.setClearWeatherTime(remainingTicks);
                if (forced) {
                    long full = getOverworldTime(overworld);
                    long tod = full % 24000L;
                    if (tod < 13000 || tod >= 22500) {
                        long night = (full - tod) + 14000L;
                        if (night < full) night += 24000L;
                        setOverworldTime(overworld, night);
                    }
                }
            }
            case SANDSTORM -> {
                wd.setRaining(false);
                wd.setThundering(false);
            }
            default -> {
            }
        }

        if (GrwmMod.getConfig().weather.announceWeather) {
            String hint = switch (type) {
                case ACID_RAIN -> "Начинается кислотный дождь. Укройтесь под крышей или наденьте шлем.";
                case BLIZZARD -> "Поднимается сильная метель. Кожаная броня защитит от холода.";
                case SANDSTORM -> "Начинается песчаная буря. Ветер усиливается.";
                case METEOR_SHOWER -> "В ночном небе начинается звездопад.";
                case WINDSTORM -> "Поднимается штормовой ветер.";
                default -> "";
            };
            broadcastOverworld(overworld, type.color + "[Погода] &f" + hint);
        }
    }

    public static void clearWeather(MinecraftServer server, boolean announce) {
        if (activeWeather == CustomWeather.NONE && !announce) return;
        CustomWeather prev = activeWeather;
        activeWeather = CustomWeather.NONE;
        forcedGlobal = false;
        remainingTicks = 0;

        ServerLevel overworld = server != null ? server.getLevel(Level.OVERWORLD) : null;
        if (overworld != null) {
            WeatherData wd = overworld.getWeatherData();
            wd.setRaining(false);
            wd.setThundering(false);
            wd.setClearWeatherTime(20 * 60 * 5);
            if (announce && prev != CustomWeather.NONE && GrwmMod.getConfig().weather.announceWeather) {
                broadcastOverworld(overworld, "&a[Погода] &7" + prev.displayName + " закончилась. Погода проясняется.");
            }
        }
    }

    private static void onTick(MinecraftServer server) {
        GrwmConfig.WeatherConfig cfg = GrwmMod.getConfig().weather;
        if (!cfg.enabled) {
            if (activeWeather != CustomWeather.NONE) clearWeather(server, false);
            return;
        }

        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld == null) return;

        // Auto-weather trigger when idle
        if (activeWeather == CustomWeather.NONE) {
            if (!cfg.autoWeatherEnabled) return;
            autoCheckCooldown--;
            if (autoCheckCooldown <= 0) {
                autoCheckCooldown = Math.max(60, cfg.checkIntervalMinutes * 60) * 20;
                if (!overworld.players().isEmpty() && ThreadLocalRandom.current().nextDouble() < cfg.triggerChance) {
                    CustomWeather chosen = pickSuitableWeather(overworld, cfg);
                    if (chosen != CustomWeather.NONE) {
                        int minSec = Math.max(30, cfg.minDurationSeconds);
                        int maxSec = Math.max(minSec, cfg.maxDurationSeconds);
                        int dur = ThreadLocalRandom.current().nextInt(minSec, maxSec + 1);
                        startWeather(server, chosen, dur, false);
                    }
                }
            }
            return;
        }

        remainingTicks--;
        if (remainingTicks <= 0) {
            clearWeather(server, true);
            return;
        }

        // End meteor shower at dawn
        if (activeWeather == CustomWeather.METEOR_SHOWER) {
            long tod = getOverworldTime(overworld) % 24000L;
            if (tod < 12500 || tod >= 23500) {
                clearWeather(server, true);
                return;
            }
        }

        int tick = server.getTickCount();
        switch (activeWeather) {
            case ACID_RAIN -> tickAcidRain(overworld, tick, cfg);
            case BLIZZARD -> tickBlizzard(overworld, tick);
            case SANDSTORM -> tickSandstorm(overworld, tick);
            case METEOR_SHOWER -> tickMeteorShower(overworld, tick);
            case WINDSTORM -> tickWindstorm(overworld, tick);
            default -> {
            }
        }
    }

    private static CustomWeather pickSuitableWeather(ServerLevel overworld, GrwmConfig.WeatherConfig cfg) {
        List<CustomWeather> pool = new ArrayList<>();
        long tod = getOverworldTime(overworld) % 24000L;
        boolean isNight = tod >= 13000 && tod < 23000;

        boolean hasRainyPlayer = false;
        boolean hasColdPlayer = false;
        boolean hasDesertPlayer = false;
        for (ServerPlayer p : overworld.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (isRainyBiome(overworld, pos)) hasRainyPlayer = true;
            if (isColdBiome(overworld, pos)) hasColdPlayer = true;
            if (isDesertBiome(overworld, pos)) hasDesertPlayer = true;
        }

        if (cfg.acidRainEnabled && hasRainyPlayer) pool.add(CustomWeather.ACID_RAIN);
        if (cfg.windstormEnabled) pool.add(CustomWeather.WINDSTORM);
        if (cfg.blizzardEnabled && hasColdPlayer) pool.add(CustomWeather.BLIZZARD);
        if (cfg.sandstormEnabled && hasDesertPlayer) pool.add(CustomWeather.SANDSTORM);
        if (cfg.meteorShowerEnabled && isNight) pool.add(CustomWeather.METEOR_SHOWER);

        if (pool.isEmpty()) return CustomWeather.NONE;
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    private static void tickAcidRain(ServerLevel level, int tick, GrwmConfig.WeatherConfig cfg) {
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (!isRainyBiome(level, pos)) continue;
            if (!level.canSeeSky(pos.above())) continue;

            if (tick % 4 == 0) {
                level.sendParticles(p, ParticleTypes.SPORE_BLOSSOM_AIR, false, false,
                        p.getX(), p.getY() + 3.5, p.getZ(), 14, 7.0, 3.0, 7.0, 0.02);
                level.sendParticles(p, ParticleTypes.COMPOSTER, false, false,
                        p.getX(), p.getY() + 2.0, p.getZ(), 6, 5.0, 2.0, 5.0, 0.01);
            }

            if (tick % 60 == 0 && !p.getAbilities().instabuild) {
                ItemStack helmet = p.getItemBySlot(EquipmentSlot.HEAD);
                if (!helmet.isEmpty() && helmet.isDamageableItem()) {
                    helmet.hurtAndBreak(1, p, EquipmentSlot.HEAD);
                    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.WEATHER, 0.35f, 1.5f);
                } else {
                    p.hurtServer(level, level.damageSources().magic(), cfg.acidRainDamage);
                    p.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0, true, false));
                }
            }
        }
    }

    private static void tickBlizzard(ServerLevel level, int tick) {
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (!isColdBiome(level, pos)) continue;
            if (!level.canSeeSky(pos.above())) continue;

            if (tick % 2 == 0) {
                level.sendParticles(p, ParticleTypes.SNOWFLAKE, false, false,
                        p.getX(), p.getY() + 2.5, p.getZ(), 24, 7.0, 3.0, 7.0, 0.06);
            }

            if (tick % 40 == 0 && !p.getAbilities().instabuild) {
                if (!hasLeatherArmor(p)) {
                    p.setTicksFrozen(Math.min(180, p.getTicksFrozen() + 30));
                    p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 50, 0, true, false));
                }
                Vec3 push = new Vec3(windDirX * 0.14, 0.0, windDirZ * 0.14);
                p.setDeltaMovement(p.getDeltaMovement().add(push));
                p.needsSync = true;
            }
        }
    }

    private static void tickSandstorm(ServerLevel level, int tick) {
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (!isDesertBiome(level, pos)) continue;
            if (!level.canSeeSky(pos.above())) continue;

            if (tick % 2 == 0) {
                level.sendParticles(p, SAND_DUST, false, false,
                        p.getX(), p.getY() + 2.0, p.getZ(), 28, 7.0, 2.5, 7.0, 0.08);
            }

            if (tick % 35 == 0 && !p.getAbilities().instabuild) {
                p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 45, 0, true, false));
                Vec3 push = new Vec3(windDirX * 0.18, 0.0, windDirZ * 0.18);
                p.setDeltaMovement(p.getDeltaMovement().add(push));
                p.needsSync = true;
            }
        }
    }

    private static void tickMeteorShower(ServerLevel level, int tick) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (!level.canSeeSky(pos.above())) continue;

            if (tick % 12 == 0) {
                double sx = p.getX() + rng.nextDouble(-24.0, 24.0);
                double sy = p.getY() + rng.nextDouble(18.0, 32.0);
                double sz = p.getZ() + rng.nextDouble(-24.0, 24.0);
                double dx = rng.nextDouble(-1.2, 1.2);
                double dz = rng.nextDouble(-1.2, 1.2);
                for (int i = 0; i < 8; i++) {
                    level.sendParticles(p, ParticleTypes.END_ROD, true, false,
                            sx + dx * i, sy - i * 0.85, sz + dz * i, 1, 0.05, 0.05, 0.05, 0.01);
                }
                level.sendParticles(p, ParticleTypes.FIREWORK, true, false,
                        sx + dx * 8, sy - 6.8, sz + dz * 8, 4, 0.2, 0.2, 0.2, 0.04);
                if (rng.nextDouble() < 0.25) {
                    level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 0.4f, 1.4f);
                }
            }

            if (tick % 100 == 0) {
                p.addEffect(new MobEffectInstance(MobEffects.LUCK, 160, 0, true, false));
                p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 260, 0, true, false));
                if (rng.nextDouble() < 0.20) {
                    ExperienceOrb.award(level, p.position().add(rng.nextDouble(-3, 3), 2.0, rng.nextDouble(-3, 3)), 3);
                }
            }
        }
    }

    private static void tickWindstorm(ServerLevel level, int tick) {
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            BlockPos pos = p.blockPosition();
            if (!level.canSeeSky(pos.above())) continue;

            if (tick % 4 == 0) {
                level.sendParticles(p, ParticleTypes.CLOUD, false, false,
                        p.getX() - windDirX * 4.0, p.getY() + 1.5, p.getZ() - windDirZ * 4.0,
                        8, 5.0, 2.0, 5.0, 0.12);
            }

            if (tick % 30 == 0) {
                if (!p.getAbilities().instabuild) {
                    Vec3 gust = new Vec3(windDirX * 0.28, 0.03, windDirZ * 0.28);
                    p.setDeltaMovement(p.getDeltaMovement().add(gust));
                    p.needsSync = true;
                }
                AABB box = p.getBoundingBox().inflate(18.0);
                for (Monster m : level.getEntitiesOfClass(Monster.class, box)) {
                    if (level.canSeeSky(m.blockPosition().above())) {
                        m.setDeltaMovement(m.getDeltaMovement().add(windDirX * 0.22, 0.02, windDirZ * 0.22));
                        m.needsSync = true;
                    }
                }
            }
        }
    }

    private static boolean hasLeatherArmor(ServerPlayer p) {
        return p.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET)
                || p.getItemBySlot(EquipmentSlot.CHEST).is(Items.LEATHER_CHESTPLATE)
                || p.getItemBySlot(EquipmentSlot.LEGS).is(Items.LEATHER_LEGGINGS)
                || p.getItemBySlot(EquipmentSlot.FEET).is(Items.LEATHER_BOOTS);
    }

    private static boolean isRainyBiome(ServerLevel level, BlockPos pos) {
        Holder<Biome> holder = level.getBiome(pos);
        return holder.value().hasPrecipitation() && !isColdBiome(level, pos);
    }

    private static boolean isColdBiome(ServerLevel level, BlockPos pos) {
        Holder<Biome> holder = level.getBiome(pos);
        if (holder.value().getBaseTemperature() <= 0.15f) return true;
        return holder.unwrapKey().map(k -> {
            String p = k.identifier().getPath();
            return p.contains("snow") || p.contains("ice") || p.contains("frozen") || p.contains("grove") || p.contains("jagged_peaks");
        }).orElse(false);
    }

    private static boolean isDesertBiome(ServerLevel level, BlockPos pos) {
        Holder<Biome> holder = level.getBiome(pos);
        return holder.unwrapKey().map(k -> {
            String p = k.identifier().getPath();
            return p.contains("desert") || p.contains("badlands");
        }).orElse(false);
    }

    private static void broadcastOverworld(ServerLevel level, String msg) {
        var comp = TextFormatter.format(msg);
        for (ServerPlayer p : level.players()) {
            p.sendSystemMessage(comp);
        }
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
