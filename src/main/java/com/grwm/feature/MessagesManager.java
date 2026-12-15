package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;

/**
 * Custom join, leave, and death messages with native 26.4 player heads.
 */
public final class MessagesManager {
    private MessagesManager() {
    }

    public static Component formatJoin(ServerPlayer player, Component original) {
        GrwmConfig.MessagesConfig cfg = GrwmMod.getConfig().messages;
        if (!cfg.enabled || cfg.joinFormat == null || cfg.joinFormat.isEmpty()) {
            return original;
        }
        return formatWithHead(player, cfg.joinFormat, null);
    }

    public static Component formatLeave(ServerPlayer player, Component original) {
        GrwmConfig.MessagesConfig cfg = GrwmMod.getConfig().messages;
        if (!cfg.enabled || cfg.leaveFormat == null || cfg.leaveFormat.isEmpty()) {
            return original;
        }
        return formatWithHead(player, cfg.leaveFormat, null);
    }

    public static Component formatDeath(ServerPlayer player, Component originalDeathMessage) {
        GrwmConfig.MessagesConfig cfg = GrwmMod.getConfig().messages;
        if (!cfg.enabled || cfg.deathFormat == null || cfg.deathFormat.isEmpty()) {
            return originalDeathMessage;
        }
        return formatWithHead(player, cfg.deathFormat, originalDeathMessage);
    }

    private static Component formatWithHead(ServerPlayer player, String template, Component deathMsg) {
        GrwmConfig.MessagesConfig cfg = GrwmMod.getConfig().messages;
        String text = template.replace("%player%", player.getGameProfile().name());

        Map<String, Component> tokens = new HashMap<>();
        if (cfg.showPlayerHead) {
            tokens.put("%head%", ChatManager.createPlayerHeadComponent(player, cfg.showHeadHat));
        } else {
            text = text.replace("%head% ", "").replace("%head%", "");
        }

        if (deathMsg != null) {
            tokens.put("%death_message%", deathMsg);
        }

        return TextFormatter.format(text, tokens);
    }
}
