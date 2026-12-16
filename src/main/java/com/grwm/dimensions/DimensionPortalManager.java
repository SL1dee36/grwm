package com.grwm.dimensions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages custom portals and teleportation for:
 * 1. Caverns Dimension (grwm:caverns) — 12 Cavern Portal Frames in 3x3 ring + 12 Cavern Tablets
 * 2. Sky Islands Dimension (grwm:sky_islands) — Glowstone Nether-style frame activated with Water Bucket
 */
public final class DimensionPortalManager {
    public static final ResourceKey<Level> CAVERNS =
            ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("grwm", "caverns"));
    public static final ResourceKey<Level> SKY_ISLANDS =
            ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("grwm", "sky_islands"));

    private static final String TAG_DISPLAY = "grwm_dim_display";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PORTALS_FILE = FabricLoader.getInstance().getConfigDir().resolve("grwm").resolve("portals.json");

    public static final class SavedFrame {
        public String dimension;
        public int x, y, z;
        public boolean filled;
        public String displayUuid;
    }

    public static final class SavedPortal {
        public String type; // "caverns" or "sky_islands"
        public String dimension;
        public boolean axisX; // for sky_islands vertical frame
        public List<int[]> blocks = new ArrayList<>();
        public List<String> displayUuids = new ArrayList<>();
    }

    private static final class PortalStore {
        public List<SavedFrame> frames = new ArrayList<>();
        public List<SavedPortal> portals = new ArrayList<>();
    }

    private static final Map<String, SavedFrame> FRAMES = new ConcurrentHashMap<>();
    private static final List<SavedPortal> PORTALS = new ArrayList<>();
    private static final Map<UUID, Long> PORTAL_COOLDOWN = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> CANCEL_BUCKET_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Vec3> OVERWORLD_RETURN = new ConcurrentHashMap<>();

    private DimensionPortalManager() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> loadPortals());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> savePortals());

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            GrwmConfig.DimensionsConfig cfg = GrwmMod.getConfig().dimensions;
            if (!cfg.enabled) return InteractionResult.PASS;

            ServerLevel level = (ServerLevel) world;
            ItemStack held = sp.getMainHandItem();
            BlockPos clicked = hitResult.getBlockPos();

            // 1. Insert Cavern Tablet into Cavern Portal Frame
            if (cfg.cavernsEnabled && DimensionItems.isCavernTablet(held)) {
                SavedFrame frame = FRAMES.get(posKey(level.dimension(), clicked));
                if (frame != null) {
                    if (frame.filled) {
                        return InteractionResult.FAIL;
                    }
                    frame.filled = true;
                    updateFrameDisplay(level, frame);
                    if (!sp.getAbilities().instabuild) {
                        held.shrink(1);
                    }
                    level.playSound(null, clicked, SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.BLOCKS, 1.0f, 1.0f);
                    level.sendParticles(ParticleTypes.END_ROD, clicked.getX() + 0.5, clicked.getY() + 1.1, clicked.getZ() + 0.5, 10, 0.25, 0.2, 0.25, 0.02);
                    tryActivateCavernPortal(level, clicked);
                    savePortals();
                    return InteractionResult.SUCCESS;
                }
            }

            // 2. Place Cavern Portal Frame
            if (cfg.cavernsEnabled && DimensionItems.isCavernFrame(held)) {
                BlockPos placePos = clicked.relative(hitResult.getDirection());
                if (!level.getBlockState(placePos).canBeReplaced()) {
                    return InteractionResult.PASS;
                }
                level.setBlock(placePos, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 3);
                SavedFrame frame = new SavedFrame();
                frame.dimension = level.dimension().identifier().toString();
                frame.x = placePos.getX();
                frame.y = placePos.getY();
                frame.z = placePos.getZ();
                frame.filled = false;
                frame.displayUuid = spawnBlockDisplay(level, placePos, DimensionItems.MODEL_FRAME, 1.005f, 0.0f).toString();
                FRAMES.put(posKey(level.dimension(), placePos), frame);
                if (!sp.getAbilities().instabuild) {
                    held.shrink(1);
                }
                level.playSound(null, placePos, SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.BLOCKS, 0.8f, 0.65f);
                savePortals();
                return InteractionResult.SUCCESS;
            }

            // 3. Activate Sky Islands Glowstone Portal with Water Bucket
            if (cfg.skyIslandsEnabled && held.is(Items.WATER_BUCKET) && level.getBlockState(clicked).is(Blocks.GLOWSTONE)) {
                BlockPos inside = clicked.relative(hitResult.getDirection());
                if (level.getBlockState(inside).isAir()) {
                    if (tryActivateSkyPortal(level, inside)) {
                        CANCEL_BUCKET_TICK.put(sp.getUUID(), level.getServer().getTickCount() + 2L);
                        if (!sp.getAbilities().instabuild) {
                            sp.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
                        }
                        level.playSound(null, inside, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.3f, 1.1f);
                        level.playSound(null, inside, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.8f, 1.3f);
                        savePortals();
                        return InteractionResult.CONSUME;
                    }
                }
            }

            return InteractionResult.PASS;
        });

        // Prevent BucketItem#use from spilling water on the same click that activated the Sky Portal
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            Long blockUntil = CANCEL_BUCKET_TICK.get(sp.getUUID());
            if (blockUntil != null && world.getServer().getTickCount() <= blockUntil) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (!(world instanceof ServerLevel level)) return;

            // Breaking a Cavern Portal Frame
            String key = posKey(level.dimension(), pos);
            SavedFrame removed = FRAMES.remove(key);
            if (removed != null) {
                removeDisplayByUuid(level, removed.displayUuid);
                if (player instanceof ServerPlayer sp && !sp.getAbilities().instabuild) {
                    level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            DimensionItems.createCavernFrame(1)));
                    if (removed.filled) {
                        level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                                DimensionItems.createCavernTablet(1)));
                    }
                }
                destroyPortalsTouching(level, pos);
                savePortals();
                return;
            }

            // Breaking Glowstone frame of Sky Islands portal
            if (state.is(Blocks.GLOWSTONE)) {
                if (destroyPortalsTouching(level, pos)) {
                    savePortals();
                }
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(DimensionPortalManager::onTick);
    }

    private static void onTick(MinecraftServer server) {
        GrwmConfig.DimensionsConfig cfg = GrwmMod.getConfig().dimensions;
        if (!cfg.enabled || PORTALS.isEmpty()) return;

        long tick = server.getTickCount();

        // Particles & pleasant ambient sounds near portals
        if (tick % 8 == 0) {
            synchronized (PORTALS) {
                for (SavedPortal portal : PORTALS) {
                    ServerLevel level = resolveLevel(server, portal.dimension);
                    if (level == null || portal.blocks.isEmpty()) continue;
                    int[] first = portal.blocks.get(0);
                    BlockPos anchor = new BlockPos(first[0], first[1], first[2]);
                    if (!hasNearbyPlayer(level, anchor, 32.0)) continue;

                    for (int[] b : portal.blocks) {
                        if ("sky_islands".equals(portal.type)) {
                            level.sendParticles(ParticleTypes.END_ROD, b[0] + 0.5, b[1] + 0.5, b[2] + 0.5, 1, 0.35, 0.35, 0.35, 0.01);
                            level.sendParticles(ParticleTypes.DRIPPING_WATER, b[0] + 0.5, b[1] + 0.8, b[2] + 0.5, 1, 0.3, 0.2, 0.3, 0.01);
                        } else {
                            level.sendParticles(ParticleTypes.SCULK_SOUL, b[0] + 0.5, b[1] + 0.6, b[2] + 0.5, 1, 0.35, 0.15, 0.35, 0.01);
                        }
                    }

                    if (tick % 64 == 0 && "sky_islands".equals(portal.type)) {
                        level.playSound(null, anchor, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.45f, 1.25f);
                    }
                }
            }
        }

        // Player portal collision & teleportation
        if (tick % 4 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) continue;
            long last = PORTAL_COOLDOWN.getOrDefault(player.getUUID(), -1000L);
            if (tick - last < cfg.portalCooldownTicks) continue;

            String dimId = player.level().dimension().identifier().toString();
            BlockPos feet = player.blockPosition();
            BlockPos head = feet.above();

            SavedPortal hit = findPortalAt(dimId, feet, head);
            if (hit != null) {
                PORTAL_COOLDOWN.put(player.getUUID(), tick);
                teleportThroughPortal(server, player, hit.type);
            }
        }
    }

    private static void teleportThroughPortal(MinecraftServer server, ServerPlayer player, String portalType) {
        ResourceKey<Level> targetKey;
        if ("caverns".equals(portalType)) {
            targetKey = player.level().dimension().equals(CAVERNS) ? Level.OVERWORLD : CAVERNS;
        } else {
            targetKey = player.level().dimension().equals(SKY_ISLANDS) ? Level.OVERWORLD : SKY_ISLANDS;
        }

        ServerLevel targetLevel = server.getLevel(targetKey);
        if (targetLevel == null) {
            player.sendSystemMessage(TextFormatter.format("&cИзмерение не загружено. Перезапустите сервер."));
            return;
        }

        if (player.level().dimension().equals(Level.OVERWORLD)) {
            OVERWORLD_RETURN.put(player.getUUID(), player.position());
        }

        Vec3 dest;
        if (targetKey.equals(Level.OVERWORLD)) {
            Vec3 ret = OVERWORLD_RETURN.get(player.getUUID());
            if (ret != null) {
                dest = ret.add(2.0, 0.5, 2.0);
            } else {
                BlockPos sp = BlockPos.containing(0, targetLevel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0), 0);
                dest = new Vec3(sp.getX() + 0.5, sp.getY() + 1.0, sp.getZ() + 0.5);
            }
        } else if (targetKey.equals(CAVERNS)) {
            dest = ensureCavernsArrival(targetLevel, player.blockPosition());
        } else {
            dest = ensureSkyIslandsArrival(targetLevel, player.blockPosition());
        }

        player.teleport(new TeleportTransition(
                targetLevel,
                dest,
                Vec3.ZERO,
                player.getYRot(),
                player.getXRot(),
                TeleportTransition.PLAY_PORTAL_SOUND
        ));
    }

    private static Vec3 ensureCavernsArrival(ServerLevel caverns, BlockPos fromPos) {
        int x = fromPos.getX();
        int z = fromPos.getZ();
        int y = 32;
        BlockPos center = new BlockPos(x, y, z);
        caverns.getChunk(x >> 4, z >> 4);

        // Carve safe 7x5x7 arrival chamber with floor & return Cavern Portal
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                caverns.setBlock(center.offset(dx, -1, dz), Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 3);
                for (int dy = 0; dy <= 3; dy++) {
                    caverns.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        caverns.setBlock(center.offset(3, 1, 3), Blocks.LANTERN.defaultBlockState(), 3);
        caverns.setBlock(center.offset(-3, 1, -3), Blocks.LANTERN.defaultBlockState(), 3);

        // Build return 3x3 Cavern Portal ring at offset (0, 0, -2) if none exists nearby
        if (!hasPortalNearby(caverns.dimension().identifier().toString(), center, 16)) {
            BlockPos pCenter = center.offset(0, 0, 0);
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    boolean ring = (Math.abs(dx) == 2 && Math.abs(dz) <= 1) || (Math.abs(dz) == 2 && Math.abs(dx) <= 1);
                    if (!ring) continue;
                    BlockPos fp = pCenter.offset(dx, -1, dz);
                    caverns.setBlock(fp, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 3);
                    SavedFrame frame = new SavedFrame();
                    frame.dimension = caverns.dimension().identifier().toString();
                    frame.x = fp.getX();
                    frame.y = fp.getY();
                    frame.z = fp.getZ();
                    frame.filled = true;
                    frame.displayUuid = spawnBlockDisplay(caverns, fp, DimensionItems.MODEL_FRAME_FILLED, 1.005f, 0.0f).toString();
                    FRAMES.put(posKey(caverns.dimension(), fp), frame);
                }
            }
            activateCavernPortalAtCenter(caverns, pCenter.below());
            savePortals();
        }

        return new Vec3(center.getX() + 2.5, center.getY() + 0.5, center.getZ() + 2.5);
    }

    private static Vec3 ensureSkyIslandsArrival(ServerLevel sky, BlockPos fromPos) {
        int x = fromPos.getX();
        int z = fromPos.getZ();
        sky.getChunk(x >> 4, z >> 4);
        int surfaceY = sky.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (surfaceY <= sky.getMinY() + 5) {
            surfaceY = 110;
            BlockPos plat = new BlockPos(x, surfaceY, z);
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (dx * dx + dz * dz <= 12) {
                        sky.setBlock(plat.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
                        sky.setBlock(plat.offset(dx, -2, dz), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
            }
        }
        BlockPos base = new BlockPos(x, surfaceY, z);

        if (!hasPortalNearby(sky.dimension().identifier().toString(), base, 20)) {
            // Build 4x5 Glowstone return portal next to arrival
            BlockPos p = base.offset(0, 0, -2);
            for (int dx = -1; dx <= 2; dx++) {
                for (int dy = 0; dy <= 4; dy++) {
                    boolean edge = dx == -1 || dx == 2 || dy == 0 || dy == 4;
                    sky.setBlock(p.offset(dx, dy, 0), edge ? Blocks.GLOWSTONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                }
            }
            tryActivateSkyPortal(sky, p.offset(0, 1, 0));
            savePortals();
        }

        return new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 1.5);
    }

    private static void tryActivateCavernPortal(ServerLevel level, BlockPos placedFrame) {
        // Any frame in a 3x3 ring is within [-2..2] of the ring's center
        for (int ox = -2; ox <= 2; ox++) {
            for (int oz = -2; oz <= 2; oz++) {
                BlockPos center = placedFrame.offset(ox, 0, oz);
                if (isFullCavernRing(level, center)) {
                    activateCavernPortalAtCenter(level, center);
                    level.playSound(null, center, SoundEvents.END_PORTAL_SPAWN, SoundSource.BLOCKS, 1.2f, 1.0f);
                    return;
                }
            }
        }
    }

    private static boolean isFullCavernRing(ServerLevel level, BlockPos center) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean ring = (Math.abs(dx) == 2 && Math.abs(dz) <= 1) || (Math.abs(dz) == 2 && Math.abs(dx) <= 1);
                if (!ring) continue;
                SavedFrame f = FRAMES.get(posKey(level.dimension(), center.offset(dx, 0, dz)));
                if (f == null || !f.filled) return false;
            }
        }
        return true;
    }

    private static void activateCavernPortalAtCenter(ServerLevel level, BlockPos center) {
        SavedPortal portal = new SavedPortal();
        portal.type = "caverns";
        portal.dimension = level.dimension().identifier().toString();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos bp = center.offset(dx, 0, dz);
                level.setBlock(bp, Blocks.LIGHT.defaultBlockState(), 3);
                portal.blocks.add(new int[]{bp.getX(), bp.getY(), bp.getZ()});
                portal.displayUuids.add(spawnBlockDisplay(level, bp, DimensionItems.MODEL_CAVERN_PORTAL, 1.01f, 0.0f).toString());
            }
        }
        synchronized (PORTALS) {
            PORTALS.add(portal);
        }
    }

    private static boolean tryActivateSkyPortal(ServerLevel level, BlockPos inside) {
        return tryBuildSkyPortalAxis(level, inside, true) || tryBuildSkyPortalAxis(level, inside, false);
    }

    private static boolean tryBuildSkyPortalAxis(ServerLevel level, BlockPos start, boolean axisX) {
        Direction left = axisX ? Direction.WEST : Direction.NORTH;
        Direction right = axisX ? Direction.EAST : Direction.SOUTH;

        // Find bottom-most air inside frame
        BlockPos bottom = start;
        int steps = 0;
        while (steps < 21 && level.getBlockState(bottom.below()).isAir()) {
            bottom = bottom.below();
            steps++;
        }
        if (!level.getBlockState(bottom.below()).is(Blocks.GLOWSTONE)) return false;

        // Find left edge
        BlockPos leftEdge = bottom;
        steps = 0;
        while (steps < 21 && level.getBlockState(leftEdge.relative(left)).isAir()) {
            leftEdge = leftEdge.relative(left);
            steps++;
        }
        if (!level.getBlockState(leftEdge.relative(left)).is(Blocks.GLOWSTONE)) return false;

        // Measure width
        int width = 0;
        BlockPos cur = leftEdge;
        while (width <= 21 && level.getBlockState(cur).isAir()) {
            cur = cur.relative(right);
            width++;
        }
        if (width < 2 || width > 21 || !level.getBlockState(cur).is(Blocks.GLOWSTONE)) return false;

        // Measure height
        int height = 0;
        cur = leftEdge;
        while (height <= 21 && level.getBlockState(cur).isAir()) {
            cur = cur.above();
            height++;
        }
        if (height < 3 || height > 21 || !level.getBlockState(cur).is(Blocks.GLOWSTONE)) return false;

        // Verify entire interior is air & perimeter is Glowstone
        for (int w = 0; w < width; w++) {
            BlockPos col = leftEdge.relative(right, w);
            if (!level.getBlockState(col.below()).is(Blocks.GLOWSTONE)) return false;
            if (!level.getBlockState(col.above(height)).is(Blocks.GLOWSTONE)) return false;
            for (int h = 0; h < height; h++) {
                BlockPos cell = col.above(h);
                if (!level.getBlockState(cell).isAir()) return false;
            }
        }
        for (int h = 0; h < height; h++) {
            if (!level.getBlockState(leftEdge.relative(left).above(h)).is(Blocks.GLOWSTONE)) return false;
            if (!level.getBlockState(leftEdge.relative(right, width).above(h)).is(Blocks.GLOWSTONE)) return false;
        }

        // Activate Sky Islands portal!
        SavedPortal portal = new SavedPortal();
        portal.type = "sky_islands";
        portal.dimension = level.dimension().identifier().toString();
        portal.axisX = axisX;
        float yaw = axisX ? 0.0f : 90.0f;

        for (int w = 0; w < width; w++) {
            for (int h = 0; h < height; h++) {
                BlockPos cell = leftEdge.relative(right, w).above(h);
                level.setBlock(cell, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.WATERLOGGED, false), 3);
                portal.blocks.add(new int[]{cell.getX(), cell.getY(), cell.getZ()});
                portal.displayUuids.add(spawnBlockDisplay(level, cell, DimensionItems.MODEL_SKY_PORTAL, 1.01f, yaw).toString());
            }
        }
        synchronized (PORTALS) {
            PORTALS.add(portal);
        }
        return true;
    }

    private static UUID spawnBlockDisplay(ServerLevel level, BlockPos pos, Identifier modelId, float scale, float yawDeg) {
        Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
        if (display == null) return UUID.randomUUID();
        display.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        display.setItemStack(DimensionItems.createDisplayStack(modelId));
        display.addTag(TAG_DISPLAY);
        Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(yawDeg));
        display.setTransformation(new Transformation(
                new Vector3f(0.0f, 0.0f, 0.0f),
                rot,
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        ));
        level.addFreshEntity(display);
        return display.getUUID();
    }

    private static void updateFrameDisplay(ServerLevel level, SavedFrame frame) {
        removeDisplayByUuid(level, frame.displayUuid);
        BlockPos pos = new BlockPos(frame.x, frame.y, frame.z);
        frame.displayUuid = spawnBlockDisplay(level, pos,
                frame.filled ? DimensionItems.MODEL_FRAME_FILLED : DimensionItems.MODEL_FRAME, 1.005f, 0.0f).toString();
    }

    private static void removeDisplayByUuid(ServerLevel level, String uuidStr) {
        if (uuidStr == null || uuidStr.isBlank()) return;
        try {
            Entity e = level.getEntity(UUID.fromString(uuidStr));
            if (e != null) e.discard();
        } catch (Exception ignored) {
        }
    }

    private static boolean destroyPortalsTouching(ServerLevel level, BlockPos brokenPos) {
        String dim = level.dimension().identifier().toString();
        boolean any = false;
        synchronized (PORTALS) {
            var it = PORTALS.iterator();
            while (it.hasNext()) {
                SavedPortal p = it.next();
                if (!dim.equals(p.dimension)) continue;
                boolean touches = false;
                for (int[] b : p.blocks) {
                    if (Math.abs(b[0] - brokenPos.getX()) <= 1
                            && Math.abs(b[1] - brokenPos.getY()) <= 1
                            && Math.abs(b[2] - brokenPos.getZ()) <= 1) {
                        touches = true;
                        break;
                    }
                }
                if (touches) {
                    for (int[] b : p.blocks) {
                        BlockPos bp = new BlockPos(b[0], b[1], b[2]);
                        if (level.getBlockState(bp).is(Blocks.LIGHT)) {
                            level.setBlock(bp, Blocks.AIR.defaultBlockState(), 3);
                        }
                    }
                    for (String id : p.displayUuids) {
                        removeDisplayByUuid(level, id);
                    }
                    it.remove();
                    any = true;
                }
            }
        }
        return any;
    }

    private static SavedPortal findPortalAt(String dimId, BlockPos feet, BlockPos head) {
        synchronized (PORTALS) {
            for (SavedPortal p : PORTALS) {
                if (!dimId.equals(p.dimension)) continue;
                for (int[] b : p.blocks) {
                    if ((b[0] == feet.getX() && b[1] == feet.getY() && b[2] == feet.getZ())
                            || (b[0] == head.getX() && b[1] == head.getY() && b[2] == head.getZ())) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private static boolean hasPortalNearby(String dimId, BlockPos center, int radius) {
        synchronized (PORTALS) {
            for (SavedPortal p : PORTALS) {
                if (!dimId.equals(p.dimension) || p.blocks.isEmpty()) continue;
                int[] b = p.blocks.get(0);
                if (Math.abs(b[0] - center.getX()) <= radius && Math.abs(b[2] - center.getZ()) <= radius) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNearbyPlayer(ServerLevel level, BlockPos pos, double radius) {
        double rSq = radius * radius;
        for (ServerPlayer p : level.players()) {
            if (p.blockPosition().distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    private static ServerLevel resolveLevel(MinecraftServer server, String dimId) {
        Identifier id = Identifier.tryParse(dimId);
        if (id == null) return null;
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }

    private static String posKey(ResourceKey<Level> dim, BlockPos pos) {
        return dim.identifier() + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    private static void loadPortals() {
        FRAMES.clear();
        synchronized (PORTALS) {
            PORTALS.clear();
        }
        if (!Files.exists(PORTALS_FILE)) return;
        try (Reader r = Files.newBufferedReader(PORTALS_FILE, StandardCharsets.UTF_8)) {
            PortalStore store = GSON.fromJson(r, PortalStore.class);
            if (store == null) return;
            if (store.frames != null) {
                for (SavedFrame f : store.frames) {
                    FRAMES.put(f.dimension + ":" + f.x + "," + f.y + "," + f.z, f);
                }
            }
            if (store.portals != null) {
                synchronized (PORTALS) {
                    PORTALS.addAll(store.portals);
                }
            }
        } catch (Exception e) {
            GrwmMod.LOGGER.error("Failed to load portals.json", e);
        }
    }

    private static void savePortals() {
        try {
            PortalStore store = new PortalStore();
            store.frames.addAll(FRAMES.values());
            synchronized (PORTALS) {
                store.portals.addAll(PORTALS);
            }
            Files.createDirectories(PORTALS_FILE.getParent());
            try (Writer w = Files.newBufferedWriter(PORTALS_FILE, StandardCharsets.UTF_8)) {
                GSON.toJson(store, w);
            }
        } catch (Exception e) {
            GrwmMod.LOGGER.error("Failed to save portals.json", e);
        }
    }
}
