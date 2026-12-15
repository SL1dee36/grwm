package com.grwm.craft;

import com.grwm.GrwmMod;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * Handles placing, opening (Right Click), and breaking custom workbench blocks in the world.
 */
public final class CustomWorkbenchManager {
    private CustomWorkbenchManager() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.PASS;
            }
            if (!GrwmMod.getConfig().crafts.enabled) {
                return InteractionResult.PASS;
            }

            BlockPos clickedPos = hitResult.getBlockPos();
            String dimId = world.dimension().identifier().toString();
            String clickedKey = CraftStorage.posKey(dimId, clickedPos.getX(), clickedPos.getY(), clickedPos.getZ());

            // 1. Right-clicking an existing placed custom workbench (when not sneaking) -> open its GUI
            if (!serverPlayer.isShiftKeyDown()) {
                String placedBenchId = CraftStorage.getPlacedWorkbench(clickedKey);
                if (placedBenchId != null) {
                    CraftModels.WorkbenchDef def = CraftStorage.getWorkbench(placedBenchId);
                    if (def != null) {
                        openWorkbench(serverPlayer, def);
                        return InteractionResult.SUCCESS;
                    }
                }
            }

            // 2. Placing a custom workbench item -> record the placed block position after placement
            ItemStack held = serverPlayer.getItemInHand(hand);
            String benchId = CustomItemFactory.getWorkbenchId(held);
            if (benchId != null && CraftStorage.getWorkbench(benchId) != null) {
                BlockPos targetPos = world.getBlockState(clickedPos).canBeReplaced()
                        ? clickedPos
                        : clickedPos.relative(hitResult.getDirection());
                String targetKey = CraftStorage.posKey(dimId, targetPos.getX(), targetPos.getY(), targetPos.getZ());
                ServerLevel serverLevel = (ServerLevel) world;
                serverLevel.getServer().execute(() -> {
                    if (!serverLevel.getBlockState(targetPos).isAir()) {
                        CraftStorage.setPlacedWorkbench(targetKey, benchId);
                    }
                });
            }

            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide()) {
                return true;
            }
            String dimId = world.dimension().identifier().toString();
            String key = CraftStorage.posKey(dimId, pos.getX(), pos.getY(), pos.getZ());
            String benchId = CraftStorage.removePlacedWorkbench(key);
            if (benchId == null) {
                return true;
            }

            CraftModels.WorkbenchDef def = CraftStorage.getWorkbench(benchId);
            if (def == null) {
                return true;
            }

            // Remove block cleanly and drop the custom workbench item back in survival
            world.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            if (!player.getAbilities().instabuild) {
                ItemStack drop = CustomItemFactory.buildWorkbenchItem(def, 1);
                ItemEntity entity = new ItemEntity(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drop);
                world.addFreshEntity(entity);
            }
            return false;
        });
    }

    public static void openWorkbench(ServerPlayer player, CraftModels.WorkbenchDef def) {
        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new CustomWorkbenchMenu(syncId, inv, def),
                TextFormatter.format(def.name)
        ));
    }
}
