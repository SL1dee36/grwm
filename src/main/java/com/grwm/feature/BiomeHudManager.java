package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Displays a clean text-only (no emoji) biome notification above the hotbar (ActionBar)
 * whenever a player crosses into a new biome.
 */
public final class BiomeHudManager {
    private static final Map<UUID, ResourceKey<Biome>> LAST_BIOME = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_SHOWN_TICK = new ConcurrentHashMap<>();

    private BiomeHudManager() {
    }

    public static void register() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.player.getUUID();
            LAST_BIOME.remove(id);
            LAST_SHOWN_TICK.remove(id);
        });

        ServerTickEvents.END_SERVER_TICK.register(BiomeHudManager::onTick);
    }

    private static void onTick(MinecraftServer server) {
        GrwmConfig.BiomeHudConfig cfg = GrwmMod.getConfig().biomeHud;
        if (!cfg.enabled) return;

        int interval = Math.max(5, cfg.checkIntervalTicks);
        long tick = server.getTickCount();
        if (tick % interval != 0) return;

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) continue;

            ServerLevel level = player.level();
            Holder<Biome> holder = level.getBiome(player.blockPosition());
            var keyOpt = holder.unwrapKey();
            if (keyOpt.isEmpty()) continue;

            ResourceKey<Biome> currentKey = keyOpt.get();
            UUID uuid = player.getUUID();
            ResourceKey<Biome> prevKey = LAST_BIOME.get(uuid);

            if (prevKey == null) {
                LAST_BIOME.put(uuid, currentKey);
                continue;
            }

            if (prevKey.equals(currentKey)) continue;

            long lastShown = LAST_SHOWN_TICK.getOrDefault(uuid, -1000L);
            if (tick - lastShown < cfg.cooldownTicks) {
                continue;
            }

            LAST_BIOME.put(uuid, currentKey);
            LAST_SHOWN_TICK.put(uuid, tick);

            sendBiomeOverlay(player, level, holder, currentKey, cfg.showClimate);
        }
    }

    private static void sendBiomeOverlay(ServerPlayer player, ServerLevel level, Holder<Biome> holder, ResourceKey<Biome> key, boolean showClimate) {
        Identifier id = key.identifier();
        String path = id.getPath();
        Biome biome = holder.value();
        float temp = biome.getBaseTemperature();

        ChatFormatting color = pickColor(level, path, temp);
        MutableComponent biomeName = Component.translatable("biome." + id.getNamespace() + "." + path)
                .withStyle(style -> style.withColor(color).withItalic(false).withBold(false));

        MutableComponent text = Component.literal("Биом: ")
                .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false))
                .append(biomeName);

        if (showClimate) {
            String climate = pickClimateLabel(level, path, temp);
            text.append(Component.literal(" | " + climate)
                    .withStyle(style -> style.withColor(ChatFormatting.DARK_GRAY).withItalic(false)));
        }

        player.sendOverlayMessage(text);
    }

    private static ChatFormatting pickColor(ServerLevel level, String path, float temp) {
        if (level.dimension().equals(Level.NETHER)) return ChatFormatting.RED;
        if (level.dimension().equals(Level.END)) return ChatFormatting.LIGHT_PURPLE;
        if (path.contains("ocean") || path.contains("river") || path.contains("beach")) return ChatFormatting.AQUA;
        if (path.contains("snow") || path.contains("ice") || path.contains("frozen") || temp <= 0.15f) return ChatFormatting.WHITE;
        if (path.contains("desert") || path.contains("badlands") || path.contains("savanna") || temp >= 1.2f) return ChatFormatting.GOLD;
        if (path.contains("cave") || path.contains("deep_dark") || path.contains("peaks") || path.contains("stony")) return ChatFormatting.GRAY;
        return ChatFormatting.GREEN;
    }

    private static String pickClimateLabel(ServerLevel level, String path, float temp) {
        if (level.dimension().equals(Level.NETHER)) return "Незер";
        if (level.dimension().equals(Level.END)) return "Энд";
        if (path.contains("deep_dark") || path.contains("cave")) return "Подземелье";
        if (path.contains("ocean")) return "Океан";
        if (temp <= 0.15f) return "Холодный климат";
        if (temp >= 1.2f) return "Жаркий климат";
        if (temp >= 0.85f) return "Тёплый климат";
        return "Умеренный климат";
    }
}
