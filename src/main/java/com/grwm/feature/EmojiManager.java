package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.objects.AtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;

/**
 * Built-in chat emojis:
 * - All emojis render cleanly in white by default.
 * - /emojis shows an evenly aligned 3-column grid.
 * - Shift + Left Click inserts :shortcode: into chat without replacing existing text;
 *   Left Click copies :shortcode: to clipboard.
 */
public final class EmojiManager {
    private static final int COLUMNS = 3;
    private static final int COL_WIDTH = 13;

    private EmojiManager() {
    }

    public static Component renderEmojiValue(String value) {
        if (value == null || value.isEmpty()) {
            return Component.empty();
        }
        if (value.startsWith("atlas:")) {
            String rest = value.substring("atlas:".length());
            int sep = rest.indexOf('|');
            if (sep > 0 && sep + 1 < rest.length()) {
                Identifier atlas = Identifier.tryParse(rest.substring(0, sep));
                Identifier sprite = Identifier.tryParse(rest.substring(sep + 1));
                if (atlas != null && sprite != null) {
                    return Component.object(new AtlasSprite(atlas, sprite));
                }
            }
        }
        // Strip legacy color codes if any so emojis stay clean white
        String clean = value.replaceAll("&[0-9a-fA-Fk-oK-OrR]", "");
        return Component.literal(clean).withStyle(ChatFormatting.WHITE);
    }

    public static void sendEmojiList(ServerPlayer player) {
        GrwmConfig.EmojiConfig cfg = GrwmMod.getConfig().emojis;
        if (!cfg.enabled || cfg.emojis.isEmpty()) {
            player.sendSystemMessage(TextFormatter.format("&cЭмодзи отключены на сервере."));
            return;
        }

        MutableComponent out = Component.empty();
        out.append(TextFormatter.format("&8━━━━━━ &f&lЭмодзи &8━━━━━━\n"));
        out.append(TextFormatter.format("&7Shift + ЛКМ: вставить в чат &8| &7ЛКМ: скопировать\n"));

        int idx = 0;
        for (Map.Entry<String, String> entry : cfg.emojis.entrySet()) {
            String code = entry.getKey();
            String val = entry.getValue();

            int col = idx % COLUMNS;
            if (idx > 0 && col == 0) {
                out.append(Component.literal("\n"));
            }

            MutableComponent cell = Component.empty();
            cell.append(renderEmojiValue(val));
            cell.append(Component.literal(" "));
            cell.append(Component.literal(code).withStyle(ChatFormatting.GRAY));
            cell.withStyle(style -> style
                    .withInsertion(code)
                    .withClickEvent(new ClickEvent.CopyToClipboard(code))
                    .withHoverEvent(new HoverEvent.ShowText(
                            TextFormatter.format("&fShift + ЛКМ &7— вставить &f" + code + " &7в чат\n&fЛКМ &7— скопировать в буфер")
                    ))
            );
            out.append(cell);

            if (col < COLUMNS - 1) {
                int pad = Math.max(2, COL_WIDTH - code.length());
                out.append(Component.literal(" ".repeat(pad)));
            }
            idx++;
        }

        player.sendSystemMessage(out);
    }
}
