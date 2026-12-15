package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SitManager {
    private static final String SEAT_TAG = "grwm_seat";
    private static final Map<UUID, SeatEntry> ACTIVE_SEATS = new ConcurrentHashMap<>();

    private record SeatEntry(ArmorStand seat, BlockPos supportPos, Vec3 restorePos) {
    }

    private SitManager() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.PASS;
            }
            if (hand != InteractionHand.MAIN_HAND || serverPlayer.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }

            GrwmConfig.SitConfig cfg = GrwmMod.getConfig().sit;
            if (!cfg.enabled) {
                return InteractionResult.PASS;
            }
            if (cfg.requireEmptyHand && !serverPlayer.getItemInHand(hand).isEmpty()) {
                return InteractionResult.PASS;
            }
            if (isSitting(serverPlayer) || serverPlayer.isPassenger()) {
                return InteractionResult.PASS;
            }
            // Only allow clicking the top face or side of a seat block within reach
            if (hitResult.getDirection() == Direction.DOWN) {
                return InteractionResult.PASS;
            }

            BlockPos pos = hitResult.getBlockPos();
            BlockState state = world.getBlockState(pos);
            if (!world.getBlockState(pos.above()).getCollisionShape(world, pos.above()).isEmpty()) {
                return InteractionResult.PASS;
            }

            Double seatYOffset = null;
            Float seatYaw = null;

            if (cfg.rightClickStairs && state.getBlock() instanceof StairBlock) {
                if (state.getValue(StairBlock.HALF) == Half.BOTTOM) {
                    seatYOffset = 0.5;
                    seatYaw = state.getValue(StairBlock.FACING).getOpposite().toYRot();
                }
            } else if (cfg.rightClickSlabs && state.getBlock() instanceof SlabBlock) {
                if (state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM) {
                    seatYOffset = 0.5;
                }
            } else if (cfg.rightClickCarpets && state.getBlock() instanceof CarpetBlock) {
                seatYOffset = 0.0625;
            }

            if (seatYOffset == null) {
                return InteractionResult.PASS;
            }

            Vec3 seatPos = new Vec3(pos.getX() + 0.5, pos.getY() + seatYOffset, pos.getZ() + 0.5);
            if (seatPos.distanceToSqr(serverPlayer.position()) > 20.25) {
                return InteractionResult.PASS;
            }

            sitAt(serverPlayer, seatPos, pos, seatYaw != null ? seatYaw : serverPlayer.getYRot());
            return InteractionResult.SUCCESS;
        });

        ServerTickEvents.END_SERVER_TICK.register(SitManager::tick);

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                standUp(handler.getPlayer(), false));

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (entity instanceof ServerPlayer player && damageTaken > 0 && GrwmMod.getConfig().sit.standOnDamage) {
                if (isSitting(player)) {
                    standUp(player, true);
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> clearAll());
    }

    public static boolean toggleSit(ServerPlayer player) {
        if (!GrwmMod.getConfig().sit.enabled) {
            return false;
        }
        if (isSitting(player)) {
            standUp(player, true);
            return true;
        }
        if (LayManager.isLaying(player)) {
            LayManager.standUp(player);
        }
        if (!player.onGround() || player.isInWater() || player.isInLava() || player.isPassenger()) {
            player.sendSystemMessage(TextFormatter.format(GrwmMod.getConfig().sit.notOnGroundMessage));
            return false;
        }

        BlockPos below = BlockPos.containing(player.getX(), player.getY() - 0.05, player.getZ());
        if (player.level().getBlockState(below).isAir()) {
            player.sendSystemMessage(TextFormatter.format(GrwmMod.getConfig().sit.cannotSitHereMessage));
            return false;
        }

        sitAt(player, player.position(), below, player.getYRot());
        return true;
    }

    public static void sitAt(ServerPlayer player, Vec3 seatPos, BlockPos supportPos, float yaw) {
        if (LayManager.isLaying(player)) {
            LayManager.standUp(player);
        }
        if (isSitting(player)) {
            standUp(player, false);
        }

        ServerLevel level = (ServerLevel) player.level();
        ArmorStand seat = new ArmorStand(level, seatPos.x, seatPos.y - 0.1, seatPos.z);
        seat.setYRot(yaw);
        seat.setInvisible(true);
        seat.setPermanentlyInvulnerable(true);
        seat.setNoGravity(true);
        seat.setSilent(true);
        byte flags = seat.getEntityData().get(ArmorStand.DATA_CLIENT_FLAGS);
        seat.getEntityData().set(ArmorStand.DATA_CLIENT_FLAGS, (byte) (flags | ArmorStand.CLIENT_FLAG_MARKER));
        seat.addTag(SEAT_TAG);

        Vec3 restorePos = new Vec3(seatPos.x, Math.max(seatPos.y + 0.1, player.getY()), seatPos.z);
        level.addFreshEntity(seat);

        if (player.startRiding(seat, true, false)) {
            ACTIVE_SEATS.put(player.getUUID(), new SeatEntry(seat, supportPos, restorePos));
        } else {
            seat.discard();
        }
    }

    public static boolean isSitting(ServerPlayer player) {
        return ACTIVE_SEATS.containsKey(player.getUUID());
    }

    public static void standUp(ServerPlayer player, boolean teleportUp) {
        SeatEntry entry = ACTIVE_SEATS.remove(player.getUUID());
        if (entry == null) {
            return;
        }
        if (player.getVehicle() == entry.seat()) {
            player.stopRiding();
        }
        if (entry.seat().isAlive()) {
            entry.seat().discard();
        }
        if (teleportUp && player.isAlive()) {
            Vec3 restore = entry.restorePos();
            player.teleportTo(restore.x, restore.y, restore.z);
        }
    }

    private static void tick(MinecraftServer server) {
        if (ACTIVE_SEATS.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, SeatEntry>> it = ACTIVE_SEATS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, SeatEntry> mapEntry = it.next();
            UUID uuid = mapEntry.getKey();
            SeatEntry entry = mapEntry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);

            if (player == null || player.isRemoved() || player.isDeadOrDying()) {
                if (entry.seat().isAlive()) {
                    entry.seat().discard();
                }
                it.remove();
                continue;
            }

            boolean stillRiding = entry.seat().isAlive() && player.getVehicle() == entry.seat();
            boolean supportValid = !player.level().getBlockState(entry.supportPos()).isAir();

            if (!stillRiding || !supportValid) {
                if (player.getVehicle() == entry.seat()) {
                    player.stopRiding();
                }
                if (entry.seat().isAlive()) {
                    entry.seat().discard();
                }
                Vec3 restore = entry.restorePos();
                player.teleportTo(restore.x, restore.y, restore.z);
                it.remove();
            } else {
                // Keep seat yaw aligned with player look direction
                entry.seat().setYRot(player.getYRot());
            }
        }
    }

    public static void clearAll() {
        for (SeatEntry entry : ACTIVE_SEATS.values()) {
            if (entry.seat().isAlive()) {
                entry.seat().discard();
            }
        }
        ACTIVE_SEATS.clear();
    }
}
