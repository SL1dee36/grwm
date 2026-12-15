package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simplified server-side /lay: puts the player into a flat prone/crawl pose (Pose.SWIMMING)
 * without spawning any fake player model, by sending a client-side barrier block directly above
 * the player's head so vanilla clients stay flat on the ground cleanly.
 */
public final class LayManager {
    private static final Map<UUID, LayEntry> ACTIVE_LAYS = new ConcurrentHashMap<>();

    private static final class LayEntry {
        ServerLevel level;
        BlockPos fakeBarrierPos;
        final BlockPos originBlock;
        int ticksActive;

        LayEntry(ServerLevel level, BlockPos fakeBarrierPos, BlockPos originBlock) {
            this.level = level;
            this.fakeBarrierPos = fakeBarrierPos;
            this.originBlock = originBlock;
            this.ticksActive = 0;
        }
    }

    private LayManager() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(LayManager::tick);

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                ACTIVE_LAYS.remove(handler.getPlayer().getUUID()));

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (entity instanceof ServerPlayer player && damageTaken > 0 && GrwmMod.getConfig().lay.standOnDamage) {
                if (isLaying(player)) {
                    standUp(player);
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ACTIVE_LAYS.clear());
    }

    public static boolean toggleLay(ServerPlayer player) {
        GrwmConfig.LayConfig cfg = GrwmMod.getConfig().lay;
        if (!cfg.enabled) {
            return false;
        }
        if (isLaying(player)) {
            standUp(player);
            return true;
        }
        if (SitManager.isSitting(player)) {
            SitManager.standUp(player, false);
        }
        if (!player.onGround() || player.isInWater() || player.isInLava() || player.isPassenger()) {
            player.sendSystemMessage(TextFormatter.format(cfg.notOnGroundMessage));
            return false;
        }

        ServerLevel level = (ServerLevel) player.level();
        BlockPos feetPos = player.blockPosition();
        BlockPos abovePos = feetPos.above();

        if (!level.getBlockState(abovePos).getCollisionShape(level, abovePos).isEmpty()) {
            player.sendSystemMessage(TextFormatter.format(cfg.cannotLayHereMessage));
            return false;
        }

        LayEntry entry = new LayEntry(level, abovePos, feetPos);
        ACTIVE_LAYS.put(player.getUUID(), entry);

        sendFakeBarrier(player, abovePos);
        player.setPose(Pose.SWIMMING);
        return true;
    }

    public static boolean isLaying(ServerPlayer player) {
        return ACTIVE_LAYS.containsKey(player.getUUID());
    }

    public static void standUp(ServerPlayer player) {
        LayEntry entry = ACTIVE_LAYS.remove(player.getUUID());
        if (entry == null) {
            return;
        }
        restoreRealBlock(player, entry.level, entry.fakeBarrierPos);
        if (player.getPose() == Pose.SWIMMING && !player.isInWater()) {
            player.setPose(Pose.STANDING);
        }
    }

    private static void tick(MinecraftServer server) {
        if (ACTIVE_LAYS.isEmpty()) {
            return;
        }
        GrwmConfig.LayConfig cfg = GrwmMod.getConfig().lay;
        Iterator<Map.Entry<UUID, LayEntry>> it = ACTIVE_LAYS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, LayEntry> mapEntry = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(mapEntry.getKey());
            LayEntry entry = mapEntry.getValue();

            if (player == null || player.isRemoved() || player.isDeadOrDying()) {
                it.remove();
                continue;
            }

            entry.ticksActive++;

            // Stand up on sneak (after short grace period), dimension change, mounting, or leaving ground
            boolean changedDim = player.level() != entry.level;
            boolean sneaked = entry.ticksActive > 5 && player.isShiftKeyDown();
            boolean movedAway = !cfg.allowCrawlMovement
                    && entry.ticksActive > 5
                    && player.blockPosition().distManhattan(entry.originBlock) > 0;
            boolean invalidState = player.isPassenger()
                    || player.isInWater()
                    || player.isInLava()
                    || (!cfg.allowCrawlMovement && !player.onGround())
                    || (cfg.allowCrawlMovement && player.fallDistance > 1.5);

            if (changedDim || sneaked || movedAway || (entry.ticksActive > 5 && invalidState)) {
                if (!changedDim) {
                    restoreRealBlock(player, entry.level, entry.fakeBarrierPos);
                }
                if (player.getPose() == Pose.SWIMMING && !player.isInWater()) {
                    player.setPose(Pose.STANDING);
                }
                it.remove();
                continue;
            }

            // If crawling movement is enabled, move the fake barrier block with the player
            if (cfg.allowCrawlMovement) {
                BlockPos desiredAbove = player.blockPosition().above();
                if (!desiredAbove.equals(entry.fakeBarrierPos)) {
                    restoreRealBlock(player, entry.level, entry.fakeBarrierPos);
                    if (entry.level.getBlockState(desiredAbove).getCollisionShape(entry.level, desiredAbove).isEmpty()) {
                        entry.fakeBarrierPos = desiredAbove;
                        sendFakeBarrier(player, desiredAbove);
                    } else {
                        // Already under a real 1-block ceiling — keep crawling without fake barrier
                        entry.fakeBarrierPos = desiredAbove;
                    }
                } else if (entry.ticksActive % 20 == 0
                        && entry.level.getBlockState(entry.fakeBarrierPos).getCollisionShape(entry.level, entry.fakeBarrierPos).isEmpty()) {
                    sendFakeBarrier(player, entry.fakeBarrierPos);
                }
            } else if (entry.ticksActive % 20 == 0) {
                sendFakeBarrier(player, entry.fakeBarrierPos);
            }

            if (player.getPose() != Pose.SWIMMING) {
                player.setPose(Pose.SWIMMING);
            }
        }
    }

    private static void sendFakeBarrier(ServerPlayer player, BlockPos pos) {
        player.connection.send(new ClientboundBlockUpdatePacket(pos, Blocks.BARRIER.defaultBlockState()));
    }

    private static void restoreRealBlock(ServerPlayer player, ServerLevel level, BlockPos pos) {
        BlockState realState = level.getBlockState(pos);
        player.connection.send(new ClientboundBlockUpdatePacket(pos, realState));
    }
}
