package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Custom server-side chat system:
 * - Native 26.4 player heads in chat
 * - Local chat (default 256 blocks) & Global chat (! prefix)
 * - Italic "nobody heard you" notice when local message reaches 0 other players
 * - Private messages (/msg, /r) with player heads
 * - Mentions (@Name) with highlight + ding sound
 * - Built-in emojis (:shortcode:)
 */
public final class ChatManager {
    private static final Pattern MENTION_PATTERN = Pattern.compile("@([A-Za-z0-9_]{3,16})");
    private static final Map<UUID, UUID> LAST_PM_TARGET = new ConcurrentHashMap<>();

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

            boolean isGlobal = !cfg.localChatEnabled;
            String content = rawText;

            if (cfg.localChatEnabled && rawText.startsWith(cfg.globalPrefix)) {
                String stripped = rawText.substring(cfg.globalPrefix.length()).trim();
                if (!stripped.isEmpty()) {
                    isGlobal = true;
                    content = stripped;
                }
            }

            List<ServerPlayer> recipients = collectRecipients(server, sender, isGlobal, cfg.localRadius);

            // Build formatted message body with emojis & mentions
            Set<ServerPlayer> mentionedPlayers = new HashSet<>();
            boolean allowColors = (isOp && cfg.allowOpColorCodes) || (!isOp && cfg.allowPlayerColorCodes);
            Component messageComponent = formatMessageBody(content, allowColors, recipients, mentionedPlayers);

            String template;
            if (isGlobal) {
                template = isOp && cfg.globalOpFormat != null && !cfg.globalOpFormat.isEmpty()
                        ? cfg.globalOpFormat
                        : cfg.globalFormat;
            } else {
                template = isOp && cfg.localOpFormat != null && !cfg.localOpFormat.isEmpty()
                        ? cfg.localOpFormat
                        : cfg.localFormat;
            }

            Component headComponent = cfg.showPlayerHead
                    ? createPlayerHeadComponent(sender, cfg.showHeadHat)
                    : Component.empty();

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

            // Send to recipients & log to server console
            server.sendSystemMessage(formatted);
            for (ServerPlayer recipient : recipients) {
                recipient.sendSystemMessage(formatted);
            }

            // Play ding sound to mentioned players (excluding sender)
            if (cfg.mentionsEnabled && cfg.mentionSound) {
                for (ServerPlayer mentioned : mentionedPlayers) {
                    if (!mentioned.getUUID().equals(sender.getUUID())) {
                        mentioned.level().playSound(
                                null,
                                mentioned.blockPosition(),
                                SoundEvents.NOTE_BLOCK_PLING.value(),
                                SoundSource.MASTER,
                                0.8f,
                                1.5f
                        );
                    }
                }
            }

            // If local chat and nobody else heard it, notify sender in italic
            if (!isGlobal && recipients.size() <= 1 && cfg.nobodyHeardMessage != null && !cfg.nobodyHeardMessage.isEmpty()) {
                sender.sendSystemMessage(TextFormatter.format(cfg.nobodyHeardMessage));
            }

            return false;
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                LAST_PM_TARGET.remove(handler.getPlayer().getUUID()));
    }

    public static int sendPrivateMessage(ServerPlayer sender, ServerPlayer target, String rawText) {
        GrwmConfig.ChatConfig cfg = GrwmMod.getConfig().chat;
        if (!cfg.privateMessagesEnabled) {
            return 0;
        }
        if (sender.getUUID().equals(target.getUUID())) {
            sender.sendSystemMessage(TextFormatter.format(cfg.pmSelfMessage));
            return 0;
        }

        MinecraftServer server = sender.level().getServer();
        boolean isOp = server != null && server.getPlayerList().isOp(sender.nameAndId());
        boolean allowColors = (isOp && cfg.allowOpColorCodes) || (!isOp && cfg.allowPlayerColorCodes);

        Component msgComp = formatMessageBody(rawText, allowColors, List.of(), null);

        Component senderHead = cfg.showPlayerHead
                ? createPlayerHeadComponent(sender, cfg.showHeadHat)
                : Component.empty();
        Component targetHead = cfg.showPlayerHead
                ? createPlayerHeadComponent(target, cfg.showHeadHat)
                : Component.empty();

        String sendTpl = cfg.pmSendFormat
                .replace("%sender%", sender.getGameProfile().name())
                .replace("%target%", target.getGameProfile().name());
        String recvTpl = cfg.pmReceiveFormat
                .replace("%sender%", sender.getGameProfile().name())
                .replace("%target%", target.getGameProfile().name());

        if (!cfg.showPlayerHead) {
            sendTpl = sendTpl.replace("%sender_head% ", "").replace("%sender_head%", "")
                    .replace("%target_head% ", "").replace("%target_head%", "");
            recvTpl = recvTpl.replace("%sender_head% ", "").replace("%sender_head%", "")
                    .replace("%target_head% ", "").replace("%target_head%", "");
        }

        Map<String, Component> tokens = new HashMap<>();
        tokens.put("%sender_head%", senderHead);
        tokens.put("%target_head%", targetHead);
        tokens.put("%message%", msgComp);

        sender.sendSystemMessage(TextFormatter.format(sendTpl, tokens));
        target.sendSystemMessage(TextFormatter.format(recvTpl, tokens));

        LAST_PM_TARGET.put(sender.getUUID(), target.getUUID());
        LAST_PM_TARGET.put(target.getUUID(), sender.getUUID());

        if (cfg.pmSound) {
            target.level().playSound(
                    null,
                    target.blockPosition(),
                    SoundEvents.EXPERIENCE_ORB_PICKUP,
                    SoundSource.MASTER,
                    0.5f,
                    1.2f
            );
        }
        return 1;
    }

    public static int replyPrivateMessage(ServerPlayer sender, String rawText) {
        GrwmConfig.ChatConfig cfg = GrwmMod.getConfig().chat;
        if (!cfg.privateMessagesEnabled) {
            return 0;
        }
        UUID lastId = LAST_PM_TARGET.get(sender.getUUID());
        MinecraftServer server = sender.level().getServer();
        ServerPlayer target = (lastId != null && server != null) ? server.getPlayerList().getPlayer(lastId) : null;
        if (target == null) {
            sender.sendSystemMessage(TextFormatter.format(cfg.pmNoReplyTargetMessage));
            return 0;
        }
        return sendPrivateMessage(sender, target, rawText);
    }

    private static List<ServerPlayer> collectRecipients(MinecraftServer server, ServerPlayer sender, boolean isGlobal, double radius) {
        List<ServerPlayer> all = server.getPlayerList().getPlayers();
        if (isGlobal || radius <= 0.0) {
            return all;
        }
        double radiusSq = radius * radius;
        List<ServerPlayer> nearby = new ArrayList<>();
        for (ServerPlayer candidate : all) {
            if (candidate.getUUID().equals(sender.getUUID())) {
                nearby.add(candidate);
            } else if (candidate.level() == sender.level() && candidate.distanceToSqr(sender) <= radiusSq) {
                nearby.add(candidate);
            }
        }
        return nearby;
    }

    private static Component formatMessageBody(
            String rawText,
            boolean allowColors,
            List<ServerPlayer> recipients,
            Set<ServerPlayer> mentionedOut
    ) {
        GrwmConfig.ChatConfig chatCfg = GrwmMod.getConfig().chat;
        GrwmConfig.EmojiConfig emojiCfg = GrwmMod.getConfig().emojis;

        Map<String, Component> tokens = new HashMap<>();
        String processed = rawText;

        // 1. Replace @Mentions with inline placeholder tokens
        if (chatCfg.mentionsEnabled && !recipients.isEmpty() && mentionedOut != null) {
            Map<String, ServerPlayer> byLowerName = new HashMap<>();
            for (ServerPlayer p : recipients) {
                byLowerName.put(p.getGameProfile().name().toLowerCase(), p);
            }

            Matcher m = MENTION_PATTERN.matcher(processed);
            StringBuilder sb = new StringBuilder();
            int idx = 0;
            while (m.find()) {
                String name = m.group(1);
                ServerPlayer target = byLowerName.get(name.toLowerCase());
                if (target != null) {
                    mentionedOut.add(target);
                    String tokenKey = "%grwm_m_" + (idx++) + "%";
                    String mentionStr = chatCfg.mentionFormat.replace("%player%", target.getGameProfile().name());
                    tokens.put(tokenKey, TextFormatter.format(mentionStr));
                    m.appendReplacement(sb, Matcher.quoteReplacement(tokenKey));
                } else {
                    m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
                }
            }
            m.appendTail(sb);
            processed = sb.toString();
        }

        // 2. Replace :emoji: shortcodes with inline placeholder tokens
        if (emojiCfg.enabled && !emojiCfg.emojis.isEmpty()) {
            int eIdx = 0;
            for (Map.Entry<String, String> entry : emojiCfg.emojis.entrySet()) {
                String code = entry.getKey();
                if (!code.isEmpty() && processed.contains(code)) {
                    String tokenKey = "%grwm_e_" + (eIdx++) + "%";
                    tokens.put(tokenKey, EmojiManager.renderEmojiValue(entry.getValue()));
                    processed = processed.replace(code, tokenKey);
                }
            }
        }

        if (allowColors) {
            return TextFormatter.format(processed, tokens);
        }

        // Plain literal text while still injecting mention & emoji components safely
        return buildLiteralWithTokens(processed, tokens);
    }

    private static MutableComponent buildLiteralWithTokens(String text, Map<String, Component> tokens) {
        if (tokens.isEmpty()) {
            return Component.literal(text);
        }
        MutableComponent root = Component.empty();
        StringBuilder buf = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            String matched = null;
            if (text.charAt(i) == '%') {
                for (String key : tokens.keySet()) {
                    if (text.startsWith(key, i)) {
                        matched = key;
                        break;
                    }
                }
            }
            if (matched != null) {
                if (!buf.isEmpty()) {
                    root.append(Component.literal(buf.toString()));
                    buf.setLength(0);
                }
                root.append(tokens.get(matched).copy());
                i += matched.length();
            } else {
                buf.append(text.charAt(i));
                i++;
            }
        }
        if (!buf.isEmpty()) {
            root.append(Component.literal(buf.toString()));
        }
        return root;
    }

    public static Component createPlayerHeadComponent(ServerPlayer player, boolean showHat) {
        ResolvableProfile profile = ResolvableProfile.createResolved(player.getGameProfile());
        return Component.object(new PlayerSprite(profile, showHat));
    }
}
