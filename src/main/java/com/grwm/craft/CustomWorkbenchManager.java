package com.grwm.craft;

import com.grwm.GrwmMod;
import com.grwm.util.TextFormatter;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Handles placing, opening (Right Click), breaking, and rendering custom 3D models
 * for custom workbench blocks in the world so they never look like vanilla crafting tables.
 */
public final class CustomWorkbenchManager {
    private static final String TAG_WB_DISPLAY = "grwm_wb_display";
    private static final Identifier MODEL_CUSTOM_WB = Identifier.fromNamespaceAndPath("grwm", "custom_workbench");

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

            // 2. Placing a custom workbench item -> record block & attach custom 3D ItemDisplay overlay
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
                        removeWorkbenchDisplay(serverLevel, targetPos);
                        spawnWorkbenchDisplay(serverLevel, targetPos);
                    }
                });
            }

            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide() || !(world instanceof ServerLevel serverLevel)) {
                return true;
            }
            String dimId = world.dimension().identifier().toString();
            String key = CraftStorage.posKey(dimId, pos.getX(), pos.getY(), pos.getZ());
            String benchId = CraftStorage.removePlacedWorkbench(key);
            if (benchId == null) {
                return true;
            }

            removeWorkbenchDisplay(serverLevel, pos);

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

    private static void spawnWorkbenchDisplay(ServerLevel level, BlockPos pos) {
        Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
        if (display == null) return;
        display.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.ITEM_MODEL, MODEL_CUSTOM_WB);
        display.setItemStack(stack);
        display.addTag(TAG_WB_DISPLAY);
        display.setTransformation(new Transformation(
                new Vector3f(0.0f, 0.0f, 0.0f),
                new Quaternionf(),
                new Vector3f(1.005f, 1.005f, 1.005f),
                new Quaternionf()
        ));
        level.addFreshEntity(display);
    }

    private static void removeWorkbenchDisplay(ServerLevel level, BlockPos pos) {
        AABB box = new AABB(pos).inflate(0.6);
        for (Display.ItemDisplay d : level.getEntitiesOfClass(Display.ItemDisplay.class, box,
                e -> e.entityTags().contains(TAG_WB_DISPLAY))) {
            d.discard();
        }
    }

    public static void openWorkbench(ServerPlayer player, CraftModels.WorkbenchDef def) {
        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new CustomWorkbenchMenu(syncId, inv, def),
                TextFormatter.format(def.name)
        ));
    }
}
