package com.grwm.boss;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Boss system:
 * 1. Dynamic 128-block radius player-count scaling for Ender Dragon, Wither, Warden, Elder Guardian, and Leviathan.
 * 2. Leviathan Ocean Conduit summoning ritual (Right Click Conduit with Heart of the Sea in any Ocean biome ->
 *    boiling water damages nearby players for 3s -> destroys conduit structure -> spawns scaled Leviathan).
 * 3. Leviathan custom combat abilities (Whirlpool pull, Lightning strikes, <50% HP Depth Phase) + fair drops.
 */
public final class BossManager {
    public static final String TAG_LEVIATHAN = "grwm_boss_leviathan";
    private static final String TAG_SCALED = "grwm_boss_scaled";

    private static final Set<Block> CONDUIT_FRAME_BLOCKS = Set.of(
            Blocks.PRISMARINE, Blocks.PRISMARINE_BRICKS, Blocks.DARK_PRISMARINE, Blocks.SEA_LANTERN
    );

    private static final List<RitualTask> ACTIVE_RITUALS = new CopyOnWriteArrayList<>();
    private static final Map<UUID, LeviathanState> ACTIVE_LEVIATHANS = new ConcurrentHashMap<>();
    private static final Map<UUID, Set<UUID>> BOSS_PARTICIPANTS = new ConcurrentHashMap<>();

    private static final class RitualTask {
        final ServerLevel level;
        final BlockPos center;
        final List<BlockPos> frameBlocks;
        int ticksLeft;

        RitualTask(ServerLevel level, BlockPos center, List<BlockPos> frameBlocks, int ticks) {
            this.level = level;
            this.center = center;
            this.frameBlocks = frameBlocks;
            this.ticksLeft = ticks;
        }
    }

    private static final class LeviathanState {
        final ElderGuardian entity;
        final ServerLevel level;
        final ServerBossEvent bossBar;
        int tickCount = 0;
        boolean phase2Triggered = false;

        LeviathanState(ElderGuardian entity, ServerLevel level, int playerCount) {
            this.entity = entity;
            this.level = level;
            this.bossBar = new ServerBossEvent(
                    UUID.randomUUID(),
                    TextFormatter.format("<gradient:#06B6D4:#A855F7>&lЛевиафан</gradient> &7(" + playerCount + " игр.)"),
                    BossEvent.BossBarColor.BLUE,
                    BossEvent.BossBarOverlay.NOTCHED_10
            );
        }
    }

    private BossManager() {
    }

    public static void register() {
        // 1. Leviathan Ocean Conduit summoning ritual
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            GrwmConfig.BossesConfig cfg = GrwmMod.getConfig().bosses;
            if (!cfg.enabled) return InteractionResult.PASS;

            ItemStack held = sp.getItemInHand(hand);
            if (!held.is(Items.HEART_OF_THE_SEA)) return InteractionResult.PASS;

            BlockPos pos = hitResult.getBlockPos();
            if (!world.getBlockState(pos).is(Blocks.CONDUIT)) return InteractionResult.PASS;

            ServerLevel serverLevel = (ServerLevel) world;
            if (!isOceanBiome(serverLevel, pos)) {
                sp.sendSystemMessage(TextFormatter.format("&cРитуал Левиафана можно провести только в океане или море!"));
                return InteractionResult.FAIL;
            }

            List<BlockPos> frame = collectConduitFrame(serverLevel, pos);
            if (frame.size() < 12) {
                sp.sendSystemMessage(TextFormatter.format("&cПостройте полную структуру Морского проводника (нужно минимум 12 блоков призмарина вокруг)."));
                return InteractionResult.FAIL;
            }

            // Consume Heart of the Sea
            if (!sp.getAbilities().instabuild) {
                held.shrink(1);
            }

            ACTIVE_RITUALS.add(new RitualTask(serverLevel, pos, frame, cfg.leviathanRitualTicks));
            serverLevel.playSound(null, pos, SoundEvents.CONDUIT_ACTIVATE, SoundSource.BLOCKS, 1.5f, 0.6f);
            broadcastNearby(serverLevel, pos, 128.0, "&b&l☠ Вода вокруг проводника начинает стремительно вскипать...");
            return InteractionResult.SUCCESS;
        });

        // 2. Auto-scale vanilla bosses on spawn based on players within 128 blocks
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (!GrwmMod.getConfig().bosses.enabled) return;
            if (!(entity instanceof LivingEntity living)) return;
            if (living.entityTags().contains(TAG_SCALED) || living.entityTags().contains(TAG_LEVIATHAN)) return;

            boolean isVanillaBoss = living instanceof WitherBoss
                    || living instanceof EnderDragon
                    || living instanceof Warden
                    || living instanceof ElderGuardian;
            if (!isVanillaBoss) return;

            int nearbyPlayers = countNearbyPlayers(world, living.position(), GrwmMod.getConfig().bosses.playerScanRadius);
            if (nearbyPlayers > 1) {
                scaleBossStats(living, nearbyPlayers);
                broadcastNearby(world, living.blockPosition(), GrwmMod.getConfig().bosses.playerScanRadius,
                        "&c☠ Босс &f" + living.getName().getString() + " &cусилился под &e" + nearbyPlayers + " &cигроков!");
            }
            living.addTag(TAG_SCALED);
        });

        // Track boss combat participants
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
            if (damageTaken <= 0 || !(source.getEntity() instanceof ServerPlayer attacker)) return;
            boolean isTracked = entity.entityTags().contains(TAG_LEVIATHAN)
                    || entity instanceof WitherBoss
                    || entity instanceof EnderDragon
                    || entity instanceof Warden;
            if (isTracked) {
                BOSS_PARTICIPANTS.computeIfAbsent(entity.getUUID(), k -> ConcurrentHashMap.newKeySet())
                        .add(attacker.getUUID());
            }
        });

        // Leviathan death drops & cleanup
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            Set<UUID> participants = BOSS_PARTICIPANTS.remove(entity.getUUID());
            LeviathanState state = ACTIVE_LEVIATHANS.remove(entity.getUUID());
            if (state == null) return;

            state.bossBar.removeAllPlayers();
            ServerLevel level = state.level;

            // Main drops at boss location
            int scaleCount = 2 + level.getRandom().nextInt(3); // 2-4 scales
            int meatCount = 3 + level.getRandom().nextInt(3);  // 3-5 meat
            level.addFreshEntity(new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(), LeviathanItems.createScale(scaleCount)));
            level.addFreshEntity(new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(), LeviathanItems.createMeat(meatCount)));

            // Bonus participation reward for every player who fought Leviathan
            if (participants != null && !participants.isEmpty()) {
                for (UUID pid : participants) {
                    ServerPlayer p = level.getServer().getPlayerList().getPlayer(pid);
                    if (p != null) {
                        p.giveExperienceLevels(5);
                        p.getInventory().add(LeviathanItems.createScale(1));
                        p.getInventory().add(LeviathanItems.createMeat(2));
                    }
                }
            }

            // 35% chance for an extra Ancient Book
            if (level.getRandom().nextDouble() <= 0.35) {
                var chosen = level.getRandom().nextBoolean() ? AncientEnchantments.DESTROYER : AncientEnchantments.EXECUTIONER;
                level.addFreshEntity(new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(),
                        AncientEnchantments.createAncientBook(level.registryAccess(), chosen, 1)));
            }

            broadcastNearby(level, entity.blockPosition(), 256.0,
                    "<gradient:#06B6D4:#A855F7>&l☠ Левиафан повержен!</gradient> &7Участники боя получили награду.");
        });

        ServerTickEvents.END_SERVER_TICK.register(BossManager::tick);

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (LeviathanState s : ACTIVE_LEVIATHANS.values()) {
                s.bossBar.removeAllPlayers();
            }
            ACTIVE_LEVIATHANS.clear();
            ACTIVE_RITUALS.clear();
            BOSS_PARTICIPANTS.clear();
        });
    }

    public static ElderGuardian spawnLeviathan(ServerLevel level, Vec3 pos) {
        GrwmConfig.BossesConfig cfg = GrwmMod.getConfig().bosses;
        int nearbyPlayers = Math.max(1, countNearbyPlayers(level, pos, cfg.playerScanRadius));

        ElderGuardian boss = new ElderGuardian(EntityTypes.ELDER_GUARDIAN, level);
        boss.setPos(pos.x, pos.y, pos.z);
        boss.setCustomName(TextFormatter.formatNoItalic("<gradient:#06B6D4:#A855F7>&lЛевиафан</gradient>"));
        boss.setCustomNameVisible(true);
        boss.setPersistenceRequired();
        boss.addTag(TAG_LEVIATHAN);
        boss.addTag(TAG_SCALED);

        setAttr(boss, Attributes.MAX_HEALTH, cfg.leviathanBaseHealth);
        setAttr(boss, Attributes.ATTACK_DAMAGE, cfg.leviathanBaseDamage);
        setAttr(boss, Attributes.SCALE, cfg.leviathanScale);
        setAttr(boss, Attributes.KNOCKBACK_RESISTANCE, 0.85);
        boss.setHealth((float) cfg.leviathanBaseHealth);

        if (nearbyPlayers > 1) {
            scaleBossStats(boss, nearbyPlayers);
        }

        level.addFreshEntity(boss);

        LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
        if (bolt != null) {
            bolt.setVisualOnly(true);
            bolt.setPos(pos.x, pos.y, pos.z);
            level.addFreshEntity(bolt);
        }

        ACTIVE_LEVIATHANS.put(boss.getUUID(), new LeviathanState(boss, level, nearbyPlayers));
        broadcastNearby(level, BlockPos.containing(pos), 256.0,
                "<gradient:#06B6D4:#A855F7>&l☠ Пробудился Левиафан!</gradient> &7Усилен под &b" + nearbyPlayers + " &7игроков.");
        return boss;
    }

    private static void tick(MinecraftServer server) {
        // 1. Tick active Ocean Conduit summoning rituals
        for (RitualTask r : ACTIVE_RITUALS) {
            r.ticksLeft--;
            Vec3 c = Vec3.atCenterOf(r.center);

            // Boiling water particles every 2 ticks
            if (r.ticksLeft % 2 == 0) {
                r.level.sendParticles(ParticleTypes.BUBBLE_POP, c.x, c.y, c.z, 25, 2.5, 2.0, 2.5, 0.25);
                r.level.sendParticles(ParticleTypes.CLOUD, c.x, c.y + 1.5, c.z, 10, 2.0, 0.5, 2.0, 0.05);
            }

            // Boiling water damages nearby players every 15 ticks
            if (r.ticksLeft % 15 == 0) {
                r.level.playSound(null, r.center, SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_AMBIENT, SoundSource.BLOCKS, 1.4f, 0.7f);
                AABB boilBox = new AABB(r.center).inflate(10.0);
                for (ServerPlayer sp : r.level.getEntitiesOfClass(ServerPlayer.class, boilBox, p -> p.isAlive() && !p.isSpectator())) {
                    if (sp.isInWater()) {
                        sp.hurtServer(r.level, r.level.damageSources().hotFloor(), GrwmMod.getConfig().bosses.leviathanBoilDamage);
                    }
                }
            }

            if (r.ticksLeft <= 0) {
                // Destroy conduit + prismarine frame structure
                r.level.setBlock(r.center, Blocks.WATER.defaultBlockState(), 3);
                for (BlockPos fp : r.frameBlocks) {
                    if (CONDUIT_FRAME_BLOCKS.contains(r.level.getBlockState(fp).getBlock())) {
                        r.level.setBlock(fp, Blocks.WATER.defaultBlockState(), 3);
                    }
                }
                r.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, c.x, c.y, c.z, 2, 1.0, 1.0, 1.0, 0.0);
                r.level.playSound(null, r.center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.5f, 0.8f);

                spawnLeviathan(r.level, c.add(0, 1.0, 0));
                ACTIVE_RITUALS.remove(r);
            }
        }

        // 2. Tick active Leviathans
        for (var entry : ACTIVE_LEVIATHANS.entrySet()) {
            LeviathanState st = entry.getValue();
            ElderGuardian boss = st.entity;
            if (!boss.isAlive() || boss.isRemoved()) {
                st.bossBar.removeAllPlayers();
                ACTIVE_LEVIATHANS.remove(entry.getKey());
                continue;
            }

            st.tickCount++;
            st.bossBar.setProgress(Math.max(0.0f, Math.min(1.0f, boss.getHealth() / boss.getMaxHealth())));

            // Sync BossBar viewers within 128 blocks
            if (st.tickCount % 20 == 0) {
                double rSq = 128.0 * 128.0;
                Set<ServerPlayer> currentViewers = new HashSet<>(st.bossBar.getPlayers());
                for (ServerPlayer sp : st.level.players()) {
                    boolean inRange = sp.distanceToSqr(boss) <= rSq;
                    if (inRange && !currentViewers.contains(sp)) st.bossBar.addPlayer(sp);
                    else if (!inRange && currentViewers.contains(sp)) st.bossBar.removePlayer(sp);
                }
            }

            // Ability 1: Whirlpool pull every 8 seconds (160 ticks)
            if (st.tickCount % 160 == 0) {
                AABB pullBox = boss.getBoundingBox().inflate(16.0);
                List<ServerPlayer> targets = st.level.getEntitiesOfClass(ServerPlayer.class, pullBox, p -> p.isAlive() && !p.isSpectator() && !p.getAbilities().instabuild);
                if (!targets.isEmpty()) {
                    st.level.playSound(null, boss.blockPosition(), SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_INSIDE, SoundSource.HOSTILE, 1.4f, 0.8f);
                    st.level.sendParticles(ParticleTypes.BUBBLE_POP, boss.getX(), boss.getY() + 1.5, boss.getZ(), 35, 3.0, 2.0, 3.0, 0.1);
                    for (ServerPlayer sp : targets) {
                        Vec3 pull = boss.position().subtract(sp.position()).normalize().scale(0.95);
                        sp.setDeltaMovement(sp.getDeltaMovement().add(pull.x, 0.25, pull.z));
                        sp.needsSync = true;
                        sp.hurtServer(st.level, st.level.damageSources().mobAttack(boss), 3.0f);
                    }
                }
            }

            // Ability 2: Ocean Lightning strike every 12 seconds (240 ticks)
            if (st.tickCount % 240 == 0) {
                AABB strikeBox = boss.getBoundingBox().inflate(24.0);
                List<ServerPlayer> targets = st.level.getEntitiesOfClass(ServerPlayer.class, strikeBox, p -> p.isAlive() && !p.isSpectator() && !p.getAbilities().instabuild);
                if (!targets.isEmpty()) {
                    ServerPlayer victim = targets.get(st.level.getRandom().nextInt(targets.size()));
                    LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(st.level, EntitySpawnReason.TRIGGERED);
                    if (bolt != null) {
                        bolt.setPos(victim.getX(), victim.getY(), victim.getZ());
                        st.level.addFreshEntity(bolt);
                    }
                }
            }

            // Phase 2 (<50% HP): summon 3 Guardian minions + brief Resistance II
            if (!st.phase2Triggered && boss.getHealth() <= boss.getMaxHealth() * 0.5f) {
                st.phase2Triggered = true;
                boss.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 120, 1));
                broadcastNearby(st.level, boss.blockPosition(), 128.0, "&b&l☠ Левиафан впадает в ярость глубин и призывает стражей!");
                for (int i = 0; i < 3; i++) {
                    Guardian g = new Guardian(EntityTypes.GUARDIAN, st.level);
                    g.setPos(boss.getX() + (i - 1) * 3.0, boss.getY() + 1.0, boss.getZ() + (i - 1) * 2.0);
                    st.level.addFreshEntity(g);
                }
            }
        }
    }

    private static void scaleBossStats(LivingEntity boss, int playerCount) {
        GrwmConfig.BossesConfig cfg = GrwmMod.getConfig().bosses;
        int extra = Math.max(0, playerCount - 1);
        double hpMult = 1.0 + (extra * cfg.healthScalePerExtraPlayer);
        double dmgMult = 1.0 + (extra * cfg.damageScalePerExtraPlayer);

        AttributeInstance maxHp = boss.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp != null) {
            double nextHp = maxHp.getBaseValue() * hpMult;
            maxHp.setBaseValue(nextHp);
            boss.setHealth((float) nextHp);
        }
        AttributeInstance atk = boss.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.setBaseValue(atk.getBaseValue() * dmgMult);
        }
    }

    private static int countNearbyPlayers(ServerLevel level, Vec3 center, double radius) {
        double rSq = radius * radius;
        int count = 0;
        for (ServerPlayer sp : level.players()) {
            if (!sp.isSpectator() && sp.isAlive() && sp.position().distanceToSqr(center) <= rSq) {
                count++;
            }
        }
        return count;
    }

    private static boolean isOceanBiome(ServerLevel level, BlockPos pos) {
        var biomeHolder = level.getBiome(pos);
        if (biomeHolder.is(BiomeTags.IS_OCEAN)) return true;
        return biomeHolder.unwrapKey().map(k -> k.identifier().getPath().contains("ocean")).orElse(false);
    }

    private static List<BlockPos> collectConduitFrame(ServerLevel level, BlockPos center) {
        List<BlockPos> found = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1 && Math.abs(dz) <= 1) continue;
                    BlockPos p = center.offset(dx, dy, dz);
                    if (CONDUIT_FRAME_BLOCKS.contains(level.getBlockState(p).getBlock())) {
                        found.add(p);
                    }
                }
            }
        }
        return found;
    }

    private static void setAttr(LivingEntity e, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr, double val) {
        AttributeInstance inst = e.getAttribute(attr);
        if (inst != null) inst.setBaseValue(val);
    }

    private static void broadcastNearby(ServerLevel level, BlockPos center, double radius, String msg) {
        double rSq = radius * radius;
        var comp = TextFormatter.format(msg);
        for (ServerPlayer sp : level.players()) {
            if (sp.blockPosition().distSqr(center) <= rSq) {
                sp.sendSystemMessage(comp);
            }
        }
    }
}
