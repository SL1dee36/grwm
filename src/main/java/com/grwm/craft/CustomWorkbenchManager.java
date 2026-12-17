package com.grwm.craft;

import com.grwm.GrwmMod;
import com.grwm.util.TextFormatter;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Handles placing, opening (Right Click), breaking, and rendering dynamic WxH 3D models
 * for custom workbench blocks in the world so they never revert to vanilla crafting tables.
 */
public final class CustomWorkbenchManager {
    private static final String TAG_WB_DISPLAY = "grwm_wb_display";

    private record PendingPlace(ServerLevel level, BlockPos pos, String dimId, String benchId, float snapYaw) {}
    private static final List<PendingPlace> PENDING = new ArrayList<>();

    private CustomWorkbenchManager() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.PASS;
            }
            if (!GrwmMod.getConfig().crafts.enabled) {
                return InteractionResult.PASS;
            }

            BlockPos clickedPos = hitResult.getBlockPos();
            String dimId = world.dimension().identifier().toString();
            String clickedKey = CraftStorage.posKey(dimId, clickedPos.getX(), clickedPos.getY(), clickedPos.getZ());

            // 1. Right-clicking an existing placed custom workbench (when not sneaking) -> open its custom GUI
            if (hand == InteractionHand.MAIN_HAND && !serverPlayer.isShiftKeyDown()) {
                String placedBenchId = CraftStorage.getPlacedWorkbench(clickedKey);
                if (placedBenchId != null) {
                    CraftModels.WorkbenchDef def = CraftStorage.getWorkbench(placedBenchId);
                    if (def != null) {
                        openWorkbench(serverPlayer, def);
                        return InteractionResult.SUCCESS;
                    }
                }
            }

            // 2. Placing a custom workbench item -> queue for END_SERVER_TICK after vanilla places the block
            ItemStack held = serverPlayer.getItemInHand(hand);
            String benchId = CustomItemFactory.getWorkbenchId(held);
            if (benchId != null && CraftStorage.getWorkbench(benchId) != null) {
                BlockPos targetPos = world.getBlockState(clickedPos).canBeReplaced()
                        ? clickedPos.immutable()
                        : clickedPos.relative(hitResult.getDirection()).immutable();
                float snapYaw = Math.round(serverPlayer.getYRot() / 90.0f) * 90.0f;
                synchronized (PENDING) {
                    PENDING.add(new PendingPlace((ServerLevel) world, targetPos, dimId, benchId, snapYaw));
                }
            }

            return InteractionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(CustomWorkbenchManager::onTick);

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

        // Clean up any orphaned displays if a workbench was removed externally
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            // Displays persist in world entities automatically; nothing extra needed unless missing
        });
    }

    private static void onTick(MinecraftServer server) {
        List<PendingPlace> batch;
        synchronized (PENDING) {
            if (PENDING.isEmpty()) return;
            batch = new ArrayList<>(PENDING);
            PENDING.clear();
        }
        for (PendingPlace pp : batch) {
            if (!pp.level.getBlockState(pp.pos).isAir()) {
                CraftModels.WorkbenchDef def = CraftStorage.getWorkbench(pp.benchId);
                if (def == null) continue;
                String targetKey = CraftStorage.posKey(pp.dimId, pp.pos.getX(), pp.pos.getY(), pp.pos.getZ());
                CraftStorage.setPlacedWorkbench(targetKey, pp.benchId);
                removeWorkbenchDisplay(pp.level, pp.pos);
                spawnWorkbenchDisplay(pp.level, pp.pos, def, pp.snapYaw);
            }
        }
    }

    private static void spawnWorkbenchDisplay(ServerLevel level, BlockPos pos, CraftModels.WorkbenchDef def, float yawDeg) {
        Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
        if (display == null) return;
        int w = Math.max(1, Math.min(5, def.width));
        int h = Math.max(1, Math.min(5, def.height));
        Identifier modelId = Identifier.fromNamespaceAndPath("grwm", "custom_workbench_" + w + "x" + h);

        display.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.ITEM_MODEL, modelId);
        display.setItemStack(stack);
        display.addTag(TAG_WB_DISPLAY);
        Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(-yawDeg));
        display.setTransformation(new Transformation(
                new Vector3f(0.0f, 0.0f, 0.0f),
                rot,
                new Vector3f(1.006f, 1.006f, 1.006f),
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
