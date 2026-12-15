package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom server MOTD formatter supporting &-codes, HEX colors (&#RRGGBB),
 * gradients (<gradient:#RRGGBB:#RRGGBB>...</gradient>), and multiple random entries.
 */
public final class MotdManager {
    private MotdManager() {
    }

    public static Component buildMotd() {
        GrwmConfig.MotdConfig cfg = GrwmMod.getConfig().motd;
        if (!cfg.enabled || cfg.entries == null || cfg.entries.isEmpty()) {
            return null;
        }

        List<GrwmConfig.MotdEntry> entries = cfg.entries;
        GrwmConfig.MotdEntry entry = entries.size() == 1
                ? entries.get(0)
                : entries.get(ThreadLocalRandom.current().nextInt(entries.size()));

        String line1 = entry.line1 != null ? entry.line1 : "";
        String line2 = entry.line2 != null ? entry.line2 : "";

        MutableComponent result = TextFormatter.format(line1);
        if (!line2.isEmpty()) {
            result.append(Component.literal("\n"));
            result.append(TextFormatter.format(line2));
        }
        return result;
    }
}
