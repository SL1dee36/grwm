package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.decoration.ArmorStand;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles Shift + Right Click on ArmorStands to open the secure server-side native GUI editor,
 * with strict ownership/concurrency locks and protection checks.
 */
public final class ArmorStandManager {
    private static final String SIT_SEAT_TAG = "grwm_seat";
    // Maps ArmorStand UUID -> Editor Player UUID to prevent concurrent editing races
    private static final Map<UUID, UUID> ACTIVE_EDITORS = new ConcurrentHashMap<>();

    private ArmorStandManager() {
    }

    public static void register() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND) {
                return InteractionResult.PASS;
            }
            if (!(player instanceof ServerPlayer serverPlayer) || !(entity instanceof ArmorStand stand)) {
                return InteractionResult.PASS;
            }
            if (!serverPlayer.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }

            GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
            if (!cfg.enabled || !cfg.enableGuiEditor) {
                return InteractionResult.PASS;
            }

            // Security checks: ignore /sit seats, invisible/marker stands, and invulnerable/protected stands
            if (stand.entityTags().contains(SIT_SEAT_TAG) || stand.isMarker() || stand.isInvisible()) {
                return InteractionResult.PASS;
            }
            if (stand.isInvulnerable() || !serverPlayer.mayInteract((ServerLevel) world, stand.blockPosition())) {
                serverPlayer.sendSystemMessage(TextFormatter.format(cfg.noPermissionMessage));
                return InteractionResult.FAIL;
            }
            if (stand.distanceToSqr(serverPlayer) > 36.0) {
                return InteractionResult.PASS;
            }

            UUID standId = stand.getUUID();
            UUID existingEditor = ACTIVE_EDITORS.putIfAbsent(standId, serverPlayer.getUUID());
            if (existingEditor != null && !existingEditor.equals(serverPlayer.getUUID())) {
                serverPlayer.sendSystemMessage(TextFormatter.format(cfg.alreadyBeingEditedMessage));
                return InteractionResult.FAIL;
            }

            serverPlayer.openMenu(new SimpleMenuProvider(
                    (syncId, inv, p) -> new ArmorStandEditorMenu(syncId, inv, stand),
                    TextFormatter.format(cfg.guiTitle)
            ));
            return InteractionResult.SUCCESS;
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                releaseAllForPlayer(handler.getPlayer().getUUID()));

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ACTIVE_EDITORS.clear());
    }

    public static void releaseLock(UUID standId, UUID playerId) {
        ACTIVE_EDITORS.remove(standId, playerId);
    }

    public static void releaseAllForPlayer(UUID playerId) {
        ACTIVE_EDITORS.entrySet().removeIf(entry -> entry.getValue().equals(playerId));
    }
}
