package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * Custom server-side TAB manager:
 * - Configurable multi-line header & footer with placeholders
 * - Custom player list display names (prefix/suffix/colors for ops, default players, and per-player overrides)
 * - Periodic refresh (no animations in v1.0.0)
 */
public final class TabManager {
    private static int tickCounter = 0;

    private TabManager() {
    }

    public static void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            server.execute(() -> updateAll(server));
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            server.execute(() -> updateAll(server));
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            GrwmConfig.TabConfig cfg = GrwmMod.getConfig().tab;
            if (!cfg.enabled) {
                return;
            }
            tickCounter++;
            if (tickCounter >= cfg.updateIntervalTicks) {
                tickCounter = 0;
                updateAll(server);
            }
        });
    }

    public static void updateAll(MinecraftServer server) {
        GrwmConfig.TabConfig cfg = GrwmMod.getConfig().tab;
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return;
        }

        if (!cfg.enabled) {
            ClientboundTabListPacket clearPacket = new ClientboundTabListPacket(Component.empty(), Component.empty());
            for (ServerPlayer player : players) {
                player.connection.send(clearPacket);
            }
            refreshPlayerListNames(server);
            return;
        }

        double mspt = server.getCurrentSmoothedTickTime();
        double tps = mspt <= 0.0 ? 20.0 : Math.min(20.0, 1000.0 / Math.max(50.0, mspt));
        String tpsStr = String.format(Locale.US, "%.1f", tps);
        String msptStr = String.format(Locale.US, "%.1f", mspt);
        String onlineStr = String.valueOf(players.size());
        String maxStr = String.valueOf(server.getMaxPlayers());

        for (ServerPlayer player : players) {
            String worldName = formatWorldName(player.level().dimension().identifier().toString());
            String pingStr = String.valueOf(player.connection.latency());
            String playerName = player.getGameProfile().name();

            Component header = buildLines(cfg.header, onlineStr, maxStr, tpsStr, msptStr, pingStr, playerName, worldName);
            Component footer = buildLines(cfg.footer, onlineStr, maxStr, tpsStr, msptStr, pingStr, playerName, worldName);

            player.connection.send(new ClientboundTabListPacket(header, footer));
        }

        if (cfg.customPlayerListNames) {
            refreshPlayerListNames(server);
        }
    }

    public static void refreshPlayerListNames(MinecraftServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return;
        }
        ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(
                EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME),
                players
        );
        server.getPlayerList().broadcastAll(packet);
    }

    public static Component buildPlayerTabName(ServerPlayer player) {
        GrwmConfig.TabConfig cfg = GrwmMod.getConfig().tab;
        if (!cfg.enabled || !cfg.customPlayerListNames) {
            return null;
        }
        MinecraftServer server = player.level().getServer();
        String name = player.getGameProfile().name();

        String prefix;
        String suffix;

        GrwmConfig.PlayerTabFormat override = cfg.playerOverrides.get(name);
        if (override != null) {
            prefix = override.prefix != null ? override.prefix : "";
            suffix = override.suffix != null ? override.suffix : "";
        } else if (server != null && server.getPlayerList().isOp(player.nameAndId())) {
            prefix = cfg.opPrefix != null ? cfg.opPrefix : "";
            suffix = cfg.opSuffix != null ? cfg.opSuffix : "";
        } else {
            prefix = cfg.defaultPrefix != null ? cfg.defaultPrefix : "";
            suffix = cfg.defaultSuffix != null ? cfg.defaultSuffix : "";
        }

        return TextFormatter.format(prefix + name + suffix);
    }

    private static Component buildLines(
            List<String> lines,
            String online,
            String max,
            String tps,
            String mspt,
            String ping,
            String playerName,
            String world
    ) {
        if (lines == null || lines.isEmpty()) {
            return Component.empty();
        }
        List<String> resolved = new ArrayList<>(lines.size());
        for (String line : lines) {
            resolved.add(line
                    .replace("%online%", online)
                    .replace("%max%", max)
                    .replace("%tps%", tps)
                    .replace("%mspt%", mspt)
                    .replace("%ping%", ping)
                    .replace("%player%", playerName)
                    .replace("%world%", world));
        }
        return TextFormatter.joinLines(resolved);
    }

    private static String formatWorldName(String dimId) {
        return switch (dimId) {
            case "minecraft:overworld" -> "Обычный мир";
            case "minecraft:the_nether" -> "Незер";
            case "minecraft:the_end" -> "Энд";
            default -> dimId;
        };
    }
}
