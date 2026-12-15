package com.grwm.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.grwm.GrwmMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GrwmConfig {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("grwm.json");

    public SitConfig sit = new SitConfig();
    public LayConfig lay = new LayConfig();
    public ChatConfig chat = new ChatConfig();
    public TabConfig tab = new TabConfig();

    public static class SitConfig {
        public boolean enabled = true;
        public boolean rightClickStairs = true;
        public boolean rightClickSlabs = true;
        public boolean rightClickCarpets = true;
        public boolean requireEmptyHand = true;
        public boolean standOnDamage = true;
        public String notOnGroundMessage = "&cНужно стоять на твёрдом блоке, чтобы сесть.";
        public String cannotSitHereMessage = "&cЗдесь нельзя сесть.";
    }

    public static class LayConfig {
        public boolean enabled = true;
        public boolean standOnDamage = true;
        public boolean allowCrawlMovement = false;
        public String notOnGroundMessage = "&cНужно стоять на твёрдом блоке, чтобы лечь.";
        public String cannotLayHereMessage = "&cЗдесь нельзя лечь.";
    }

    public static class ChatConfig {
        public boolean enabled = true;
        public boolean showPlayerHead = true;
        public boolean showHeadHat = true;
        public String format = "%head% &#E2E8F0%player%&8: &f%message%";
        public String opFormat = "%head% &#FFAA00&l[Admin] &f%player%&8: &f%message%";
        public boolean allowOpColorCodes = true;
        public boolean allowPlayerColorCodes = false;
    }

    public static class TabConfig {
        public boolean enabled = true;
        public int updateIntervalTicks = 40;
        public List<String> header = List.of(
                "",
                "<gradient:#38BDF8:#818CF8>&lGRWM SERVER</gradient>",
                "&7Minecraft 26.4 &8• &7Онлайн: &f%online%&8/&f%max%",
                ""
        );
        public List<String> footer = List.of(
                "",
                "&7TPS: &a%tps% &8| &7MSPT: &e%mspt%ms &8| &7Пинг: &b%ping%ms",
                "&7Мир: &f%world%",
                ""
        );
        public boolean customPlayerListNames = true;
        public String defaultPrefix = "&7";
        public String defaultSuffix = "";
        public String opPrefix = "&#FFAA00&l[Admin] &f";
        public String opSuffix = "";
        public Map<String, PlayerTabFormat> playerOverrides = new LinkedHashMap<>();
    }

    public static class PlayerTabFormat {
        public String prefix = "";
        public String suffix = "";

        public PlayerTabFormat() {
        }

        public PlayerTabFormat(String prefix, String suffix) {
            this.prefix = prefix;
            this.suffix = suffix;
        }
    }

    public static GrwmConfig load() {
        if (Files.exists(CONFIG_PATH)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                GrwmConfig loaded = GSON.fromJson(reader, GrwmConfig.class);
                if (loaded != null) {
                    loaded.ensureDefaults();
                    loaded.save();
                    return loaded;
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read config {}, using defaults", CONFIG_PATH, e);
            }
        }
        GrwmConfig config = new GrwmConfig();
        config.save();
        return config;
    }

    private void ensureDefaults() {
        if (sit == null) sit = new SitConfig();
        if (lay == null) lay = new LayConfig();
        if (chat == null) chat = new ChatConfig();
        if (tab == null) tab = new TabConfig();
        if (tab.header == null) tab.header = List.of();
        if (tab.footer == null) tab.footer = List.of();
        if (tab.playerOverrides == null) tab.playerOverrides = new LinkedHashMap<>();
        if (tab.updateIntervalTicks < 5) tab.updateIntervalTicks = 5;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            GrwmMod.LOGGER.error("Failed to save config {}", CONFIG_PATH, e);
        }
    }
}
