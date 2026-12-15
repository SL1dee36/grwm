package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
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
 * - Replaces :shortcode: tokens in chat and private messages with configured glyphs/colors/atlas sprites.
 * - Provides /emojis (clickable list in chat that inserts the shortcode into the player's chat input).
 */
public final class EmojiManager {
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
        return TextFormatter.format(value);
    }

    public static void sendEmojiList(ServerPlayer player) {
        GrwmConfig.EmojiConfig cfg = GrwmMod.getConfig().emojis;
        if (!cfg.enabled || cfg.emojis.isEmpty()) {
            player.sendSystemMessage(TextFormatter.format("&cЭмодзи отключены на сервере."));
            return;
        }

        MutableComponent out = Component.empty();
        out.append(TextFormatter.format(cfg.listHeader + "\n"));

        int count = 0;
        for (Map.Entry<String, String> entry : cfg.emojis.entrySet()) {
            String code = entry.getKey();
            String val = entry.getValue();

            if (count > 0) {
                out.append(Component.literal(count % 6 == 0 ? "\n" : "  "));
            }

            MutableComponent item = Component.empty();
            item.append(renderEmojiValue(val));
            item.append(TextFormatter.format(" &7" + code));
            item.withStyle(style -> style
                    .withClickEvent(new ClickEvent.SuggestCommand(code))
                    .withHoverEvent(new HoverEvent.ShowText(
                            TextFormatter.format("&aКликни, чтобы вставить &f" + code)
                    ))
            );
            out.append(item);
            count++;
        }

        player.sendSystemMessage(out);
    }
}
