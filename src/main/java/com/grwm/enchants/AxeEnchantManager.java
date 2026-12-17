package com.grwm.enchants;

import com.grwm.GrwmMod;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Axe Ancient Enchantments:
 * - Lumberjack (grwm:lumberjack): chopping a log without Shift breaks the HIGHEST connected log instead
 *   (one block per chop, top-to-bottom, without breaking the whole tree at once); Shift = normal axe
 * - Silkworm (grwm:silkworm): Shift+RMB on stripped log/wood restores bark using stick or bonemeal + 2 durability
 * - Executioner (grwm:executioner 1-3): crit applies Weakness, extra armor damage, shield disable, lvl3 mob stun
 * - Tomahawk (grwm:tomahawk): Shift+RMB throws axe; locks axe in hand during flight/return;
 *   returns immediately if mob survives, pierces through if mob is killed until hitting a block, then animates return.
 */
public final class AxeEnchantManager {
    private static final List<ThrownTomahawk> THROWN_AXES = new CopyOnWriteArrayList<>();
    private static final Map<UUID, ThrownTomahawk> IN_FLIGHT_BY_OWNER = new ConcurrentHashMap<>();

    private static final class ThrownTomahawk {
        final ServerLevel level;
        final UUID ownerId;
        final ItemStack axeRef;
        final Display.ItemDisplay visual;
        final boolean hasLoyalty;
        final boolean fromCreative;
        final float damage;
        final float baseYaw;
        final double gravity;
        final double maxDistance;
        final int maxTicks;
        final int fireAspectLevel;
        final Set<UUID> hitEntities = new HashSet<>();
        Vec3 pos;
        Vec3 velocity;
        double distanceTraveled = 0.0;
        int ticksAlive = 0;
        boolean stuckInBlock = false;
        int stuckTicks = 0;
        boolean returning = false;
        int returnTicks = 0;
        float spinAngle = 0.0f;

        ThrownTomahawk(ServerLevel level, UUID ownerId, ItemStack axeRef, Display.ItemDisplay visual, Vec3 pos, Vec3 velocity, float baseYaw, boolean hasLoyalty, boolean fromCreative, float damage, double gravity, double maxDistance, int maxTicks, int fireAspectLevel) {
            this.level = level;
            this.ownerId = ownerId;
            this.axeRef = axeRef;
            this.visual = visual;
            this.pos = pos;
            this.velocity = velocity;
            this.baseYaw = baseYaw;
            this.hasLoyalty = hasLoyalty;
            this.fromCreative = fromCreative;
            this.damage = damage;
            this.gravity = gravity;
            this.maxDistance = maxDistance;
            this.maxTicks = maxTicks;
            this.fireAspectLevel = fireAspectLevel;
        }
    }

    public static boolean isTomahawkLocked(ServerPlayer player, ItemStack held) {
        if (player == null || !IN_FLIGHT_BY_OWNER.containsKey(player.getUUID())) {
            return false;
        }
        return !held.isEmpty() && AncientEnchantments.getLevel(held, player.level().registryAccess(), AncientEnchantments.TOMAHAWK) > 0;
    }

    private AxeEnchantManager() {
    }

    public static void register() {
        // Block breaking/attacking blocks while Tomahawk is in flight
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            if (!world.isClientSide() && player instanceof ServerPlayer sp && isTomahawkLocked(sp, sp.getItemInHand(hand))) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // 1. Lumberjack: when breaking a log without Shift, break the HIGHEST connected log instead (1 block per chop)
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide() || !(world instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) {
                return true;
            }
            if (isTomahawkLocked(sp, sp.getMainHandItem())) return false;
            if (!GrwmMod.getConfig().ancientEnchants.enabled || sp.isShiftKeyDown()) return true;
            if (!state.is(BlockTags.LOGS)) return true;

            ItemStack tool = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(tool, serverLevel.registryAccess(), AncientEnchantments.LUMBERJACK) <= 0) {
                return true;
            }

            List<BlockPos> connected = collectTreeLogs(serverLevel, pos, GrwmMod.getConfig().ancientEnchants.lumberjackMaxLogs);
            if (connected.isEmpty()) {
                return true; // No logs above — break the bottom log normally
            }

            // Pick the highest connected log (and farthest horizontally on tie)
            BlockPos highest = connected.get(0);
            for (BlockPos candidate : connected) {
                if (candidate.getY() > highest.getY()
                        || (candidate.getY() == highest.getY() && candidate.distSqr(pos) > highest.distSqr(pos))) {
                    highest = candidate;
                }
            }

            if (!sp.mayInteract(serverLevel, highest)) {
                return true;
            }

            // Break ONLY that top log, keep the bottom log intact for the next chop
            serverLevel.destroyBlock(highest, !sp.getAbilities().instabuild, sp);
            if (!sp.getAbilities().instabuild) {
                tool.hurtAndBreak(1, sp, EquipmentSlot.MAINHAND);
            }
            return false;
        });

        // 2. Silkworm: Shift + RMB on stripped log/wood restores bark
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (isTomahawkLocked(sp, sp.getMainHandItem())) {
                return InteractionResult.FAIL;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || !sp.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }

            ItemStack tool = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(tool, world.registryAccess(), AncientEnchantments.SILKWORM) <= 0) {
                return InteractionResult.PASS;
            }

            BlockPos pos = hitResult.getBlockPos();
            BlockState state = world.getBlockState(pos);
            Identifier key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (!key.getPath().startsWith("stripped_")) {
                return InteractionResult.PASS;
            }

            String unstrippedPath = key.getPath().substring("stripped_".length());
            Block restoredBlock = BuiltInRegistries.BLOCK.getValue(Identifier.fromNamespaceAndPath(key.getNamespace(), unstrippedPath));
            if (restoredBlock == Blocks.AIR) {
                return InteractionResult.PASS;
            }

            ServerLevel serverLevel = (ServerLevel) world;
            if (!sp.mayInteract(serverLevel, pos)) return InteractionResult.FAIL;

            int matSlot = findBarkMaterialSlot(sp);
            if (!sp.getAbilities().instabuild && matSlot < 0) {
                return InteractionResult.PASS;
            }

            BlockState restoredState = restoredBlock.defaultBlockState();
            if (state.hasProperty(RotatedPillarBlock.AXIS) && restoredState.hasProperty(RotatedPillarBlock.AXIS)) {
                restoredState = restoredState.setValue(RotatedPillarBlock.AXIS, state.getValue(RotatedPillarBlock.AXIS));
            }

            serverLevel.setBlock(pos, restoredState, 3);
            if (!sp.getAbilities().instabuild) {
                sp.getInventory().getItem(matSlot).shrink(1);
                tool.hurtAndBreak(2, sp, EquipmentSlot.MAINHAND);
            }

            serverLevel.playSound(null, pos, SoundEvents.AXE_STRIP, SoundSource.BLOCKS, 0.8f, 1.3f);
            serverLevel.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0.02);
            return InteractionResult.SUCCESS;
        });

        // 3. Executioner: critical hit bonus effects + Tomahawk lock while in flight
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (isTomahawkLocked(sp, sp.getMainHandItem())) {
                return InteractionResult.FAIL;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || !(entity instanceof LivingEntity target)) {
                return InteractionResult.PASS;
            }

            // Must be a critical hit (falling / jumping)
            if (sp.fallDistance <= 0.0f || sp.onGround() || sp.isInWater()) {
                return InteractionResult.PASS;
            }

            ItemStack weapon = sp.getMainHandItem();
            int lvl = AncientEnchantments.getLevel(weapon, world.registryAccess(), AncientEnchantments.EXECUTIONER);
            if (lvl <= 0) {
                return InteractionResult.PASS;
            }

            // Weakness I for 3 seconds
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 0));

            // Extra armor durability damage: +2 / +4 / +6
            int armorDmg = lvl * 2;
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                ItemStack armor = target.getItemBySlot(slot);
                if (!armor.isEmpty() && armor.isDamageableItem()) {
                    armor.hurtAndBreak(armorDmg, target, slot);
                }
            }

            // Shield disable: +1s / +2s / +3s
            if (target instanceof ServerPlayer targetPlayer) {
                targetPlayer.getCooldowns().addCooldown(new ItemStack(Items.SHIELD), lvl * 20);
                if (targetPlayer.isBlocking()) {
                    targetPlayer.stopUsingItem();
                }
            } else if (lvl >= 3) {
                // Short stun on mobs at level 3
                target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 30, 4));
                target.addEffect(new MobEffectInstance(MobEffects.MINING_FATIGUE, 30, 4));
            }

            ServerLevel serverLevel = (ServerLevel) world;
            serverLevel.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 12, 0.3, 0.3, 0.3, 0.15);
            return InteractionResult.PASS;
        });

        // 4. Tomahawk (1-3): RMB WITHOUT Shift throws axe; Shift+RMB does NOT throw
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack axe = sp.getMainHandItem();
            if (isTomahawkLocked(sp, axe)) {
                return InteractionResult.FAIL;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || sp.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            int lvl = AncientEnchantments.getLevel(axe, world.registryAccess(), AncientEnchantments.TOMAHAWK);
            if (lvl <= 0) {
                return InteractionResult.PASS;
            }

            ServerLevel serverLevel = (ServerLevel) world;
            boolean loyalty = AncientEnchantments.getLevel(axe, world.registryAccess(), Enchantments.LOYALTY) > 0;
            int fireAspect = AncientEnchantments.getLevel(axe, world.registryAccess(), Enchantments.FIRE_ASPECT);
            boolean creative = sp.getAbilities().instabuild;

            // Level scaling:
            // lvl 1: standard arc (speed 1.32, gravity -0.055, range 22)
            // lvl 2: farther & flatter (speed 1.60, gravity -0.028, range 34)
            // lvl 3: very far & almost laser-flat (speed 1.95, gravity -0.008, range 52)
            double speed = lvl >= 3 ? 1.95 : (lvl == 2 ? 1.60 : 1.32);
            double loft = lvl >= 3 ? 0.03 : (lvl == 2 ? 0.09 : 0.14);
            double gravity = lvl >= 3 ? -0.008 : (lvl == 2 ? -0.028 : -0.055);
            double maxDist = lvl >= 3 ? 52.0 : (lvl == 2 ? 34.0 : 22.0);
            int maxTicks = lvl >= 3 ? 58 : (lvl == 2 ? 46 : 36);
            float dmgMult = lvl >= 3 ? 1.33f : (lvl == 2 ? 1.15f : 1.0f);
            float dmg = computeAxeThrowDamage(axe) * dmgMult;

            ItemStack visualCopy = axe.copy();
            // Visually & functionally lock axe in player's hand while in flight
            sp.getCooldowns().addCooldown(axe, 200);

            Vec3 look = sp.getLookAngle().normalize();
            Vec3 start = sp.getEyePosition().add(look.scale(0.6));
            Vec3 vel = look.scale(speed).add(0.0, loft, 0.0);

            Display.ItemDisplay visual = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, serverLevel);
            visual.setPos(start.x, start.y, start.z);
            visual.setYRot(sp.getYRot());
            visual.setItemStack(visualCopy);
            visual.setPosRotInterpolationDuration(1);
            visual.setTransformationInterpolationDuration(1);
            visual.setTransformationInterpolationDelay(0);
            if (fireAspect > 0) {
                visual.setRemainingFireTicks(120);
            }
            serverLevel.addFreshEntity(visual);

            ThrownTomahawk tomahawk = new ThrownTomahawk(serverLevel, sp.getUUID(), visualCopy, visual, start, vel, sp.getYRot(), loyalty, creative, dmg, gravity, maxDist, maxTicks, fireAspect);
            updateTomahawkVisual(tomahawk, sp.getYRot());
            THROWN_AXES.add(tomahawk);
            IN_FLIGHT_BY_OWNER.put(sp.getUUID(), tomahawk);
            serverLevel.playSound(null, sp.blockPosition(), SoundEvents.TRIDENT_THROW.value(), SoundSource.PLAYERS, 0.85f, 1.15f);
            return InteractionResult.SUCCESS;
        });

        // Tick flying & returning tomahawks
        ServerTickEvents.END_SERVER_TICK.register(AxeEnchantManager::tickTomahawks);

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (ThrownTomahawk t : THROWN_AXES) {
                if (t.visual.isAlive()) t.visual.discard();
            }
            THROWN_AXES.clear();
            IN_FLIGHT_BY_OWNER.clear();
        });
    }

    private static void tickTomahawks(net.minecraft.server.MinecraftServer server) {
        if (THROWN_AXES.isEmpty()) return;
        for (ThrownTomahawk t : THROWN_AXES) {
            t.ticksAlive++;
            ServerPlayer owner = server.getPlayerList().getPlayer(t.ownerId);

            // If owner disconnected or died, discard cleanly
            if (owner == null || !owner.isAlive() || owner.level() != t.level) {
                finishTomahawk(server, t);
                continue;
            }

            // Phase 2: Animated return flight straight back to player's hand
            if (t.returning) {
                t.returnTicks++;
                Vec3 handTarget = owner.position().add(0.0, 1.15, 0.0);
                Vec3 toOwner = handTarget.subtract(t.pos);
                double dist = toOwner.length();
                double returnSpeed = t.hasLoyalty ? 1.85 : 1.45;

                if (dist <= 1.35 || t.returnTicks > 55) {
                    finishTomahawk(server, t);
                    continue;
                }

                Vec3 step = toOwner.normalize().scale(Math.min(returnSpeed, dist));
                t.pos = t.pos.add(step);
                t.spinAngle = (t.spinAngle - 62.0f) % 360.0f;
                updateTomahawkVisual(t, (float) (Math.toDegrees(Math.atan2(-step.x, step.z))));
                if (t.fireAspectLevel > 0) {
                    t.visual.setRemainingFireTicks(40);
                    t.level.sendParticles(ParticleTypes.FLAME, t.pos.x, t.pos.y, t.pos.z, 3, 0.12, 0.12, 0.12, 0.02);
                    t.level.sendParticles(ParticleTypes.SMOKE, t.pos.x, t.pos.y, t.pos.z, 1, 0.08, 0.08, 0.08, 0.01);
                } else {
                    t.level.sendParticles(ParticleTypes.CRIT, t.pos.x, t.pos.y, t.pos.z, 1, 0.06, 0.06, 0.06, 0.0);
                }
                continue;
            }

            // Brief impact pause when stuck in a block (3 ticks), then animate return
            if (t.stuckInBlock) {
                t.stuckTicks++;
                if (t.stuckTicks >= (t.hasLoyalty ? 1 : 4)) {
                    t.stuckInBlock = false;
                    t.returning = true;
                }
                continue;
            }

            // Phase 1: Outbound ballistic arc with level-scaled gravity & air drag
            t.velocity = t.velocity.scale(0.992).add(0.0, t.gravity, 0.0);
            Vec3 next = t.pos.add(t.velocity);
            t.distanceTraveled += t.velocity.length();

            // Check entity hit along flight segment
            AABB searchBox = new AABB(t.pos, next).inflate(0.95);
            List<LivingEntity> entities = t.level.getEntitiesOfClass(LivingEntity.class, searchBox,
                    e -> e.isAlive()
                            && !e.getUUID().equals(t.ownerId)
                            && !t.hitEntities.contains(e.getUUID())
                            && e.getBoundingBox().inflate(0.45).clip(t.pos, next).isPresent());

            if (!entities.isEmpty()) {
                LivingEntity victim = entities.get(0);
                t.hitEntities.add(victim.getUUID());
                var dmgSource = t.level.damageSources().playerAttack(owner);
                victim.hurtServer(t.level, dmgSource, t.damage);
                victim.knockback(0.45, -t.velocity.x, -t.velocity.z, dmgSource, t.damage);

                Vec3 hitPos = victim.position().add(0, victim.getBbHeight() * 0.55, 0);
                t.level.playSound(null, victim.blockPosition(), SoundEvents.TRIDENT_HIT, SoundSource.PLAYERS, 0.9f, 1.0f);
                t.level.sendParticles(ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 12, 0.25, 0.25, 0.25, 0.15);
                if (t.fireAspectLevel > 0) {
                    victim.igniteForSeconds(4 * t.fireAspectLevel);
                    t.level.sendParticles(ParticleTypes.FLAME, hitPos.x, hitPos.y, hitPos.z, 14, 0.3, 0.35, 0.3, 0.06);
                    t.level.playSound(null, victim.blockPosition(), SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 0.6f, 1.2f);
                }

                // Damage the axe in player's hand in survival
                if (!t.fromCreative) {
                    ItemStack held = owner.getMainHandItem();
                    if (!held.isEmpty() && held.isDamageableItem()
                            && AncientEnchantments.getLevel(held, t.level.registryAccess(), AncientEnchantments.TOMAHAWK) > 0) {
                        held.hurtAndBreak(1, owner, EquipmentSlot.MAINHAND);
                    }
                }

                // If mob SURVIVED -> immediately start animated return back to player!
                // If mob WAS KILLED -> pierce right through and keep flying until hitting a block!
                if (victim.isAlive()) {
                    t.pos = hitPos;
                    updateTomahawkVisual(t, t.baseYaw);
                    t.returning = true;
                    continue;
                }
            }

            // Check block collision along flight segment
            HitResult blockHit = t.level.clip(new ClipContext(t.pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, t.visual));
            if (blockHit.getType() == HitResult.Type.BLOCK) {
                t.pos = blockHit.getLocation();
                updateTomahawkVisual(t, t.baseYaw);
                t.level.playSound(null, BlockPos.containing(t.pos), SoundEvents.TRIDENT_HIT_GROUND, SoundSource.BLOCKS, 0.85f, 1.1f);
                t.level.sendParticles(ParticleTypes.CRIT, t.pos.x, t.pos.y, t.pos.z, 6, 0.15, 0.15, 0.15, 0.08);
                t.stuckInBlock = true;
                t.stuckTicks = 0;
                continue;
            }

            // Max distance reached without hitting a block -> start animated return
            if (t.distanceTraveled >= t.maxDistance || t.ticksAlive > t.maxTicks) {
                t.pos = next;
                updateTomahawkVisual(t, t.baseYaw);
                t.returning = true;
                continue;
            }

            // Continue spinning forward smoothly along ballistic arc
            t.pos = next;
            t.spinAngle = (t.spinAngle + 58.0f) % 360.0f;
            updateTomahawkVisual(t, t.baseYaw);
            if (t.fireAspectLevel > 0) {
                t.visual.setRemainingFireTicks(40);
                t.level.sendParticles(ParticleTypes.FLAME, t.pos.x, t.pos.y, t.pos.z, 3, 0.12, 0.12, 0.12, 0.02);
                t.level.sendParticles(ParticleTypes.SMOKE, t.pos.x, t.pos.y, t.pos.z, 1, 0.08, 0.08, 0.08, 0.01);
            }
        }
    }

    private static void updateTomahawkVisual(ThrownTomahawk t, float yawDeg) {
        if (!t.visual.isAlive()) return;
        t.visual.setPos(t.pos.x, t.pos.y, t.pos.z);
        t.visual.setYRot(yawDeg);
        // Align axe blade along flight path (Y 90 deg) and spin smoothly end-over-end around Z
        Quaternionf rot = new Quaternionf()
                .rotateY((float) Math.toRadians(90.0))
                .rotateZ((float) Math.toRadians(-t.spinAngle));
        t.visual.setTransformationInterpolationDelay(0);
        t.visual.setTransformationInterpolationDuration(1);
        t.visual.setTransformation(new Transformation(
                new Vector3f(0.0f, 0.0f, 0.0f),
                rot,
                new Vector3f(1.1f, 1.1f, 1.1f),
                new Quaternionf()
        ));
    }

    private static void finishTomahawk(net.minecraft.server.MinecraftServer server, ThrownTomahawk t) {
        if (t.visual.isAlive()) {
            t.visual.discard();
        }
        THROWN_AXES.remove(t);
        IN_FLIGHT_BY_OWNER.remove(t.ownerId, t);

        ServerPlayer owner = server.getPlayerList().getPlayer(t.ownerId);
        if (owner != null && owner.isAlive()) {
            // Clear the lock cooldown on the axe immediately upon catching it
            owner.getCooldowns().addCooldown(t.axeRef, 0);
            t.level.playSound(null, owner.blockPosition(), SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, 0.8f, 1.25f);
        }
    }

    private static List<BlockPos> collectTreeLogs(ServerLevel level, BlockPos start, int maxLogs) {
        List<BlockPos> found = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        Queue<BlockPos> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);

        while (!queue.isEmpty() && found.size() < maxLogs) {
            BlockPos cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos next = cur.offset(dx, dy, dz);
                        if (visited.add(next) && level.getBlockState(next).is(BlockTags.LOGS)) {
                            found.add(next);
                            queue.add(next);
                            if (found.size() >= maxLogs) break;
                        }
                    }
                }
            }
        }
        return found;
    }

    private static int findBarkMaterialSlot(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.is(Items.STICK) || s.is(Items.BONE_MEAL)) {
                return i;
            }
        }
        return -1;
    }

    private static float computeAxeThrowDamage(ItemStack axe) {
        if (axe.is(Items.NETHERITE_AXE)) return 7.5f;
        if (axe.is(Items.DIAMOND_AXE) || axe.is(Items.IRON_AXE) || axe.is(Items.STONE_AXE)) return 6.75f;
        return 5.25f;
    }
}
