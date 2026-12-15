package com.grwm.enchants;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pickaxe Ancient Enchantments:
 * - Auto-Smelt (grwm:auto_smelt)
 * - Resonance (grwm:resonance)
 * - Destroyer (grwm:destroyer, lvl 1: 1x2x1, lvl 2: 3x3x1, lvl 3: 3x3x3 soft rock only)
 * - Torchbearer (grwm:torchbearer, places torch from inv or temporary magic light)
 */
public final class PickaxeEnchantManager {
    private static final Set<UUID> DESTROYER_LOCK = ConcurrentHashMap.newKeySet();
    private static final Map<MagicLightKey, Integer> MAGIC_LIGHTS = new ConcurrentHashMap<>();

    private record MagicLightKey(ServerLevel level, BlockPos pos) {
    }

    private static final Set<Block> SOFT_ROCKS = Set.of(
            Blocks.STONE, Blocks.DEEPSLATE, Blocks.NETHERRACK,
            Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE,
            Blocks.TUFF, Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK,
            Blocks.COBBLESTONE, Blocks.COBBLED_DEEPSLATE,
            Blocks.SANDSTONE, Blocks.RED_SANDSTONE, Blocks.END_STONE,
            Blocks.BLACKSTONE, Blocks.BASALT, Blocks.SMOOTH_BASALT,
            Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.GRAVEL,
            Blocks.SAND, Blocks.RED_SAND, Blocks.CLAY, Blocks.TERRACOTTA,
            Blocks.SOUL_SAND, Blocks.SOUL_SOIL, Blocks.MUD, Blocks.PACKED_MUD
    );

    private PickaxeEnchantManager() {
    }

    public static void register() {
        // Auto-Smelt on block break
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide() || !(world instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) {
                return true;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled || sp.getAbilities().instabuild) {
                return true;
            }
            ItemStack tool = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(tool, serverLevel.registryAccess(), AncientEnchantments.AUTO_SMELT) <= 0) {
                return true;
            }

            List<ItemStack> drops = Block.getDrops(state, serverLevel, pos, blockEntity, sp, tool);
            if (drops.isEmpty()) return true;

            boolean smeltedAny = false;
            List<ItemStack> finalDrops = new ArrayList<>();
            for (ItemStack drop : drops) {
                var recipeOpt = serverLevel.recipeAccess().getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(drop), serverLevel);
                if (recipeOpt.isPresent()) {
                    ItemStack smelted = recipeOpt.get().value().assemble(new SingleRecipeInput(drop));
                    if (!smelted.isEmpty()) {
                        smelted.setCount(smelted.getCount() * drop.getCount());
                        finalDrops.add(smelted);
                        smeltedAny = true;
                        continue;
                    }
                }
                finalDrops.add(drop);
            }

            if (!smeltedAny) {
                return true;
            }

            serverLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            for (ItemStack out : finalDrops) {
                serverLevel.addFreshEntity(new ItemEntity(serverLevel, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, out));
            }
            tool.hurtAndBreak(1, sp, EquipmentSlot.MAINHAND);
            serverLevel.sendParticles(ParticleTypes.FLAME, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 8, 0.25, 0.25, 0.25, 0.02);
            serverLevel.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.25f, 1.6f);

            // Still trigger Resonance & Destroyer if present
            handlePostBreakEffects(serverLevel, sp, pos, state, tool);
            return false;
        });

        // Resonance & Destroyer on normal block break
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide() || !(world instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) {
                return;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled) return;
            handlePostBreakEffects(serverLevel, sp, pos, state, sp.getMainHandItem());
        });

        // Torchbearer: Right Click wall/ground with pickaxe
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            if (!GrwmMod.getConfig().ancientEnchants.enabled) return InteractionResult.PASS;

            ItemStack tool = sp.getMainHandItem();
            if (AncientEnchantments.getLevel(tool, world.registryAccess(), AncientEnchantments.TORCHBEARER) <= 0) {
                return InteractionResult.PASS;
            }

            Direction face = hitResult.getDirection();
            if (face == Direction.DOWN) return InteractionResult.PASS;

            BlockPos placePos = hitResult.getBlockPos().relative(face);
            ServerLevel serverLevel = (ServerLevel) world;
            if (!serverLevel.getBlockState(placePos).canBeReplaced() || !sp.mayInteract(serverLevel, placePos)) {
                return InteractionResult.PASS;
            }

            // 1. Try placing a real torch from inventory
            int torchSlot = findTorchSlot(sp);
            if (torchSlot >= 0) {
                BlockState torchState = face == Direction.UP
                        ? Blocks.TORCH.defaultBlockState()
                        : Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, face);
                if (torchState.canSurvive(serverLevel, placePos)) {
                    serverLevel.setBlock(placePos, torchState, 3);
                    if (!sp.getAbilities().instabuild) {
                        sp.getInventory().getItem(torchSlot).shrink(1);
                    }
                    serverLevel.playSound(null, placePos, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 0.7f, 1.2f);
                    return InteractionResult.SUCCESS;
                }
            }

            // 2. Otherwise place temporary magic light orb (costs 3 durability)
            if (!sp.getAbilities().instabuild && tool.getMaxDamage() - tool.getDamageValue() <= 3) {
                return InteractionResult.PASS;
            }
            BlockState lightState = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 14);
            serverLevel.setBlock(placePos, lightState, 3);
            if (!sp.getAbilities().instabuild) {
                tool.hurtAndBreak(3, sp, EquipmentSlot.MAINHAND);
            }
            MAGIC_LIGHTS.put(new MagicLightKey(serverLevel, placePos), GrwmMod.getConfig().ancientEnchants.torchbearerLightDurationTicks);
            serverLevel.sendParticles(ParticleTypes.FLAME, placePos.getX() + 0.5, placePos.getY() + 0.5, placePos.getZ() + 0.5, 10, 0.15, 0.15, 0.15, 0.01);
            serverLevel.playSound(null, placePos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.6f, 1.4f);
            return InteractionResult.SUCCESS;
        });

        // Tick temporary magic lights
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (MAGIC_LIGHTS.isEmpty()) return;
            Iterator<Map.Entry<MagicLightKey, Integer>> it = MAGIC_LIGHTS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<MagicLightKey, Integer> entry = it.next();
                int left = entry.getValue() - 1;
                MagicLightKey key = entry.getKey();
                if (left <= 0 || !key.level().getBlockState(key.pos()).is(Blocks.LIGHT)) {
                    if (key.level().getBlockState(key.pos()).is(Blocks.LIGHT)) {
                        key.level().setBlock(key.pos(), Blocks.AIR.defaultBlockState(), 3);
                    }
                    it.remove();
                } else {
                    entry.setValue(left);
                    if (left % 25 == 0) {
                        key.level().sendParticles(ParticleTypes.SMALL_FLAME,
                                key.pos().getX() + 0.5, key.pos().getY() + 0.5, key.pos().getZ() + 0.5,
                                1, 0.05, 0.05, 0.05, 0.0);
                    }
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (MagicLightKey key : MAGIC_LIGHTS.keySet()) {
                if (key.level().getBlockState(key.pos()).is(Blocks.LIGHT)) {
                    key.level().setBlock(key.pos(), Blocks.AIR.defaultBlockState(), 3);
                }
            }
            MAGIC_LIGHTS.clear();
        });
    }

    private static void handlePostBreakEffects(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, ItemStack tool) {
        // 1. Resonance: highlight same ore within 4 blocks
        if (AncientEnchantments.getLevel(tool, level.registryAccess(), AncientEnchantments.RESONANCE) > 0 && isOre(state.getBlock())) {
            int found = 0;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -4; dy <= 4; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos check = pos.offset(dx, dy, dz);
                        if (level.getBlockState(check).is(state.getBlock())) {
                            level.sendParticles(player, ParticleTypes.END_ROD, true, true,
                                    check.getX() + 0.5, check.getY() + 0.5, check.getZ() + 0.5,
                                    6, 0.3, 0.3, 0.3, 0.01);
                            found++;
                        }
                    }
                }
            }
            if (found > 0) {
                level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.BLOCKS, 0.7f, 1.3f);
            }
        }

        // 2. Destroyer: area mining on soft rock when NOT sneaking
        int destroyerLvl = AncientEnchantments.getLevel(tool, level.registryAccess(), AncientEnchantments.DESTROYER);
        if (destroyerLvl > 0 && !player.isShiftKeyDown() && SOFT_ROCKS.contains(state.getBlock())) {
            if (!DESTROYER_LOCK.add(player.getUUID())) {
                return;
            }
            try {
                List<BlockPos> targets = collectDestroyerTargets(player, pos, destroyerLvl);
                for (BlockPos targetPos : targets) {
                    if (tool.isEmpty() || (!player.getAbilities().instabuild && tool.getMaxDamage() - tool.getDamageValue() <= 1)) {
                        break;
                    }
                    BlockState targetState = level.getBlockState(targetPos);
                    if (!SOFT_ROCKS.contains(targetState.getBlock()) || !player.mayInteract(level, targetPos)) {
                        continue;
                    }
                    level.destroyBlock(targetPos, !player.getAbilities().instabuild, player);
                    if (!player.getAbilities().instabuild) {
                        tool.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
                    }
                }
            } finally {
                DESTROYER_LOCK.remove(player.getUUID());
            }
        }
    }

    private static List<BlockPos> collectDestroyerTargets(ServerPlayer player, BlockPos center, int level) {
        List<BlockPos> list = new ArrayList<>();
        if (level == 1) {
            // 1x2x1 vertical
            list.add(player.getXRot() < -35.0f ? center.above() : center.below());
            return list;
        }
        if (level == 2) {
            // 3x3x1 perpendicular to player look direction
            Direction look = player.getDirection();
            boolean verticalPitch = Math.abs(player.getXRot()) > 50.0f;
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) continue;
                    if (verticalPitch) {
                        list.add(center.offset(a, 0, b));
                    } else if (look.getAxis() == Direction.Axis.Z) {
                        list.add(center.offset(a, b, 0));
                    } else {
                        list.add(center.offset(0, b, a));
                    }
                }
            }
            return list;
        }
        // lvl 3: 3x3x3 cube
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    list.add(center.offset(dx, dy, dz));
                }
            }
        }
        return list;
    }

    private static boolean isOre(Block block) {
        String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
        return path.endsWith("_ore") || path.equals("ancient_debris");
    }

    private static int findTorchSlot(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).is(Items.TORCH)) {
                return i;
            }
        }
        return -1;
    }
}
