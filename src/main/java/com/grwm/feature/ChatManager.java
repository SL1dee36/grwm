package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.HashMap;
import java.util.Map;

/**
 * Custom server-side chat formatter with native Minecraft 26.4 player heads
 * rendered via the built-in `object` text component (works on pure vanilla clients).
 */
public final class ChatManager {
    private ChatManager() {
    }

    public static void register() {
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) -> {
            GrwmConfig.ChatConfig cfg = GrwmMod.getConfig().chat;
            if (!cfg.enabled) {
                return true;
            }

            MinecraftServer server = sender.level().getServer();
            if (server == null) {
                return true;
            }

            String rawText = message.signedContent();
            boolean isOp = server.getPlayerList().isOp(sender.nameAndId());
            String template = isOp && cfg.opFormat != null && !cfg.opFormat.isEmpty()
                    ? cfg.opFormat
                    : cfg.format;

            Component headComponent = cfg.showPlayerHead
                    ? createPlayerHeadComponent(sender, cfg.showHeadHat)
                    : Component.empty();

            boolean allowColors = (isOp && cfg.allowOpColorCodes) || (!isOp && cfg.allowPlayerColorCodes);
            Component messageComponent = allowColors
                    ? TextFormatter.format(rawText)
                    : Component.literal(rawText);

            String withPlayerName = template.replace("%player%", sender.getGameProfile().name());
            if (!cfg.showPlayerHead) {
                withPlayerName = withPlayerName.replace("%head% ", "").replace("%head%", "");
            }

            Map<String, Component> tokens = new HashMap<>();
            if (cfg.showPlayerHead) {
                tokens.put("%head%", headComponent);
            }
            tokens.put("%message%", messageComponent);

            MutableComponent formatted = TextFormatter.format(withPlayerName, tokens);

            // Broadcast to all players and server console
            server.getPlayerList().broadcastSystemMessage(formatted, false);
            return false;
        });
    }

    public static Component createPlayerHeadComponent(ServerPlayer player, boolean showHat) {
        ResolvableProfile profile = ResolvableProfile.createResolved(player.getGameProfile());
        return Component.object(new PlayerSprite(profile, showHat));
    }
}
