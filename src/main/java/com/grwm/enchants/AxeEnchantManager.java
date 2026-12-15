package com.grwm.enchants;

import com.grwm.GrwmMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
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
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Axe Ancient Enchantments:
 * - Lumberjack (grwm:lumberjack): breaks connected logs top-to-bottom gradually (2 ticks/block), respects Shift
 * - Silkworm (grwm:silkworm): Shift+RMB on stripped log/wood restores bark using stick or bonemeal + 2 durability
 * - Executioner (grwm:executioner 1-3): crit applies Weakness, extra armor damage, shield disable, lvl3 mob stun
 * - Tomahawk (grwm:tomahawk): Shift+RMB throws axe up to 15 blocks, 75% base damage, Loyalty returns immediately
 */
public final class AxeEnchantManager {
    private static final List<TreeTask> TREE_TASKS = new CopyOnWriteArrayList<>();
    private static final List<ThrownTomahawk> THROWN_AXES = new CopyOnWriteArrayList<>();

    private static final class TreeTask {
        final ServerLevel level;
        final UUID playerId;
        final List<BlockPos> logs; // sorted top-to-bottom
        int index = 0;
        int tickCooldown = 0;

        TreeTask(ServerLevel level, UUID playerId, List<BlockPos> logs) {
            this.level = level;
            this.playerId = playerId;
            this.logs = logs;
        }
    }

    private static final class ThrownTomahawk {
        final ServerLevel level;
        final UUID ownerId;
        final ItemStack axeStack;
        final Display.ItemDisplay visual;
        final Vec3 velocity;
        final boolean hasLoyalty;
        final boolean fromCreative;
        final float damage;
        Vec3 pos;
        double distanceTraveled = 0.0;
        int ticksAlive = 0;
        boolean stuck = false;
        int stuckTicks = 0;

        ThrownTomahawk(ServerLevel level, UUID ownerId, ItemStack axeStack, Display.ItemDisplay visual, Vec3 pos, Vec3 velocity, boolean hasLoyalty, boolean fromCreative, float damage) {
            this.level = level;
            this.ownerId = ownerId;
            this.axeStack = axeStack;
            this.visual = visual;
            this.pos = pos;
            this.velocity = velocity;
            this.hasLoyalty = hasLoyalty;
            this.fromCreative = fromCreative;
            this.damage = damage;
        }
    }

    private AxeEnchantManager() {
    }

    public static void register() {
        // 1. Lumberjack: top-to-bottom gradual tree felling when NOT sneaking
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide() || !(world instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) {
                return;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || sp.isShiftKeyDown()) return;
            if (!state.is(BlockTags.LOGS)) return;

            ItemStack tool = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(tool, serverLevel.registryAccess(), AncientEnchantments.LUMBERJACK) <= 0) {
                return;
            }

            List<BlockPos> connected = collectTreeLogs(serverLevel, pos, GrwmMod.getConfig().ancientEnchants.lumberjackMaxLogs);
            if (!connected.isEmpty()) {
                // Sort top-to-bottom so it fells from the crown downward!
                connected.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
                TREE_TASKS.add(new TreeTask(serverLevel, sp.getUUID(), connected));
            }
        });

        // 2. Silkworm: Shift + RMB on stripped log/wood restores bark
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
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

        // 3. Executioner: critical hit bonus effects
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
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

        // 4. Tomahawk: Shift + RMB in air throws axe up to 15 blocks
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || !sp.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }

            ItemStack axe = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(axe, world.registryAccess(), AncientEnchantments.TOMAHAWK) <= 0) {
                return InteractionResult.PASS;
            }

            ServerLevel serverLevel = (ServerLevel) world;
            boolean loyalty = AncientEnchantments.getLevel(axe, world.registryAccess(), Enchantments.LOYALTY) > 0;
            boolean creative = sp.getAbilities().instabuild;
            float dmg = computeAxeThrowDamage(axe);

            ItemStack thrownCopy = axe.copy();
            if (!creative) {
                sp.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }

            Vec3 start = sp.getEyePosition();
            Vec3 vel = sp.getLookAngle().normalize().scale(1.15);

            Display.ItemDisplay visual = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, serverLevel);
            visual.setPos(start.x, start.y, start.z);
            visual.setYRot(sp.getYRot());
            visual.setItemStack(thrownCopy.copy());
            serverLevel.addFreshEntity(visual);

            THROWN_AXES.add(new ThrownTomahawk(serverLevel, sp.getUUID(), thrownCopy, visual, start, vel, loyalty, creative, dmg));
            serverLevel.playSound(null, sp.blockPosition(), SoundEvents.TRIDENT_THROW.value(), SoundSource.PLAYERS, 0.8f, 1.2f);
            return InteractionResult.SUCCESS;
        });

        // Tick tree felling tasks & flying tomahawks
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            tickTreeTasks(server);
            tickTomahawks(server);
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (ThrownTomahawk t : THROWN_AXES) {
                if (t.visual.isAlive()) t.visual.discard();
                t.level.addFreshEntity(new ItemEntity(t.level, t.pos.x, t.pos.y, t.pos.z, t.axeStack));
            }
            THROWN_AXES.clear();
            TREE_TASKS.clear();
        });
    }

    private static void tickTreeTasks(net.minecraft.server.MinecraftServer server) {
        if (TREE_TASKS.isEmpty()) return;
        Iterator<TreeTask> it = TREE_TASKS.iterator();
        while (it.hasNext()) {
            TreeTask task = it.next();
            if (task.tickCooldown > 0) {
                task.tickCooldown--;
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(task.playerId);
            if (player == null || player.isRemoved() || task.index >= task.logs.size()) {
                TREE_TASKS.remove(task);
                continue;
            }
            ItemStack tool = player.getMainHandItem();
            if (!player.getAbilities().instabuild && (tool.isEmpty() || tool.getMaxDamage() - tool.getDamageValue() <= 1)) {
                TREE_TASKS.remove(task);
                continue;
            }

            BlockPos logPos = task.logs.get(task.index++);
            BlockState logState = task.level.getBlockState(logPos);
            if (logState.is(BlockTags.LOGS) && player.mayInteract(task.level, logPos)) {
                task.level.destroyBlock(logPos, !player.getAbilities().instabuild, player);
                if (!player.getAbilities().instabuild) {
                    tool.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
                }
            }
            task.tickCooldown = 1; // 1 log every 2 ticks
        }
    }

    private static void tickTomahawks(net.minecraft.server.MinecraftServer server) {
        if (THROWN_AXES.isEmpty()) return;
        for (ThrownTomahawk t : THROWN_AXES) {
            t.ticksAlive++;

            if (t.stuck) {
                t.stuckTicks++;
                if (t.stuckTicks >= 30) { // 1.5 seconds -> return to hand
                    returnTomahawk(server, t);
                    THROWN_AXES.remove(t);
                }
                continue;
            }

            Vec3 next = t.pos.add(t.velocity);
            t.distanceTraveled += t.velocity.length();

            boolean hitSomething = false;

            // Check entity hit along flight segment with generous hitbox
            AABB searchBox = new AABB(t.pos, next).inflate(0.9);
            List<LivingEntity> entities = t.level.getEntitiesOfClass(LivingEntity.class, searchBox,
                    e -> e.isAlive() && !e.getUUID().equals(t.ownerId)
                            && e.getBoundingBox().inflate(0.45).clip(t.pos, next).isPresent());
            if (!entities.isEmpty()) {
                LivingEntity victim = entities.get(0);
                ServerPlayer owner = server.getPlayerList().getPlayer(t.ownerId);
                var dmgSource = owner != null
                        ? t.level.damageSources().playerAttack(owner)
                        : t.level.damageSources().generic();
                victim.hurtServer(t.level, dmgSource, t.damage);
                victim.knockback(0.45, -t.velocity.x, -t.velocity.z, dmgSource, t.damage);
                t.pos = victim.position().add(0, victim.getBbHeight() * 0.5, 0);
                t.visual.setPos(t.pos.x, t.pos.y, t.pos.z);
                t.level.playSound(null, victim.blockPosition(), SoundEvents.TRIDENT_HIT, SoundSource.PLAYERS, 0.9f, 1.0f);
                t.level.sendParticles(ParticleTypes.CRIT, t.pos.x, t.pos.y, t.pos.z, 10, 0.25, 0.25, 0.25, 0.15);
                if (!t.fromCreative && t.axeStack.isDamageableItem()) {
                    t.axeStack.setDamageValue(Math.min(t.axeStack.getMaxDamage() - 1, t.axeStack.getDamageValue() + 1));
                }
                hitSomething = true;
            }

            // Check block hit
            if (!hitSomething) {
                HitResult blockHit = t.level.clip(new ClipContext(t.pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, t.visual));
                if (blockHit.getType() == HitResult.Type.BLOCK) {
                    t.pos = blockHit.getLocation();
                    t.visual.setPos(t.pos.x, t.pos.y, t.pos.z);
                    t.level.playSound(null, BlockPos.containing(t.pos), SoundEvents.TRIDENT_HIT_GROUND, SoundSource.BLOCKS, 0.8f, 1.1f);
                    hitSomething = true;
                }
            }

            if (hitSomething || t.distanceTraveled >= 15.0 || t.ticksAlive > 30) {
                if (t.hasLoyalty) {
                    // Loyalty: return immediately!
                    returnTomahawk(server, t);
                    THROWN_AXES.remove(t);
                } else {
                    // Stick visibly for 1.5s (30 ticks), then return to hand
                    t.stuck = true;
                    t.stuckTicks = 0;
                }
            } else {
                t.pos = next;
                t.visual.setPos(t.pos.x, t.pos.y, t.pos.z);
                t.visual.setXRot((t.visual.getXRot() + 45.0f) % 360.0f);
            }
        }
    }

    private static void returnTomahawk(net.minecraft.server.MinecraftServer server, ThrownTomahawk t) {
        if (t.visual.isAlive()) {
            t.visual.discard();
        }
        if (t.fromCreative) {
            return;
        }
        ServerPlayer owner = server.getPlayerList().getPlayer(t.ownerId);
        if (owner != null && owner.isAlive()) {
            if (owner.getMainHandItem().isEmpty()) {
                owner.setItemInHand(InteractionHand.MAIN_HAND, t.axeStack);
            } else if (!owner.getInventory().add(t.axeStack)) {
                t.level.addFreshEntity(new ItemEntity(t.level, owner.getX(), owner.getY(), owner.getZ(), t.axeStack));
            }
            t.level.playSound(null, owner.blockPosition(), SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, 0.8f, 1.2f);
        } else {
            ItemEntity drop = new ItemEntity(t.level, t.pos.x, t.pos.y, t.pos.z, t.axeStack);
            drop.setPickUpDelay(0);
            t.level.addFreshEntity(drop);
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
