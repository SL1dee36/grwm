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
import java.util.function.Supplier;

/**
 * Manages separate JSON config files under config/grwm/ — one file per feature:
 * - config/grwm/sit.json
 * - config/grwm/lay.json
 * - config/grwm/chat.json
 * - config/grwm/messages.json
 * - config/grwm/emojis.json
 * - config/grwm/itemframe.json
 * - config/grwm/tab.json
 * - config/grwm/motd.json
 * - config/grwm/armorstand.json
 */
public class GrwmConfig {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final Path CONFIG_DIR = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("grwm");

    public ModulesConfig modules;
    public SitConfig sit;
    public LayConfig lay;
    public ChatConfig chat;
    public MessagesConfig messages;
    public EmojiConfig emojis;
    public ItemFrameConfig itemFrame;
    public TabConfig tab;
    public MotdConfig motd;
    public ArmorStandConfig armorStand;
    public CraftsConfig crafts;
    public FletchingConfig fletching;
    public AncientEnchantsConfig ancientEnchants;
    public MobsConfig mobs;
    public BossesConfig bosses;
    public EventsConfig events;
    public BiomeHudConfig biomeHud;
    public WeatherConfig weather;
    public DimensionsConfig dimensions;
    public ResourcePackConfig resourcePack;

    public static class ModulesConfig {
        public String sit = "enable";
        public String lay = "enable";
        public String chat = "enable";
        public String messages = "enable";
        public String emojis = "enable";
        public String itemFrame = "enable";
        public String tab = "enable";
        public String motd = "enable";
        public String armorStand = "enable";
        public String crafts = "enable";
        public String fletching = "enable";
        public String ancientEnchants = "enable";
        public String adaptiveMobs = "enable";
        public String bosses = "enable";
        public String events = "enable";
        public String biomeHud = "enable";
        public String weather = "enable";
        public String dimensions = "enable";
        public String resourcePack = "enable";

        public static boolean isOn(String value) {
            if (value == null) return true;
            String v = value.trim().toLowerCase();
            return !v.equals("disable") && !v.equals("disabled") && !v.equals("false") && !v.equals("off") && !v.equals("0");
        }
    }

    public static class AncientEnchantsConfig {
        public boolean enabled = true;
        public boolean generateBooksInLoot = true;
        public float normalDungeonBookChance = 0.08f;
        public float ultraRareBookChance = 0.025f;
        public float endBastionBonusChance = 0.08f;
        public float bossDropChance = 0.20f;
        public int lumberjackMaxLogs = 64;
        public int torchbearerLightDurationTicks = 1200;
        public int parryWindowTicks = 6;
        public double reaperHeadChance = 0.05;
        public double reaperXpMultiplier = 1.25;
        public int anvilTierBaseXp = 15; // lvl 1 = 15, lvl 2 = 30 (x2), lvl 3 = 60 (x2)
    }

    public static class MobsConfig {
        public boolean enabled = true;
        public double maxHealthBonus = 0.45;  // up to +45% HP near maxed players
        public double maxDamageBonus = 0.30;  // up to +30% damage near maxed players
        public double eliteSpawnChance = 0.10;
        public int eliteMinPlayerPower = 40;
        public double eliteAncientBookChance = 0.04;
    }

    public static class BossesConfig {
        public boolean enabled = true;
        public double playerScanRadius = 128.0;
        public double healthScalePerExtraPlayer = 0.40;
        public double damageScalePerExtraPlayer = 0.10;
        public double leviathanBaseHealth = 450.0;
        public double leviathanBaseDamage = 11.0;
        public double leviathanScale = 2.2;
        public int leviathanRitualTicks = 60; // 3 seconds boiling water
        public float leviathanBoilDamage = 1.5f;
        public int leviathanUpgradeAnvilCost = 10;
        public double leviathanArmorResistPerPoint = 0.012; // 1.2% per armor point
        public double leviathanArmorProcPerPoint = 0.015;   // 1.5% per armor point
        public float leviathanThornsDamage = 3.0f;
        public int leviathanSlownessTicks = 200; // 10 seconds
    }

    public static class EventsConfig {
        public boolean enabled = true;
        public boolean bloodMoonEnabled = true;
        public double bloodMoonChance = 0.10; // 10% chance at sunset
        public double bloodMoonXpMultiplier = 2.0;
        public boolean meteorEnabled = true;
        public int meteorIntervalMinutes = 120;
        public int meteorMinOnlinePlayers = 2;
        public int meteorMaxDistanceFromSpawn = 1500;
    }

    public static class BiomeHudConfig {
        public boolean enabled = true;
        public int checkIntervalTicks = 10;
        public int cooldownTicks = 40;
        public boolean showClimate = true;
    }

    public static class WeatherConfig {
        public boolean enabled = true;
        public boolean autoWeatherEnabled = true;
        public int checkIntervalMinutes = 5;
        public double triggerChance = 0.28;
        public int minDurationSeconds = 120;
        public int maxDurationSeconds = 240;
        public boolean acidRainEnabled = true;
        public float acidRainDamage = 1.0f;
        public boolean blizzardEnabled = true;
        public boolean sandstormEnabled = true;
        public boolean meteorShowerEnabled = true;
        public boolean windstormEnabled = true;
        public boolean announceWeather = true;
    }

    public static class DimensionsConfig {
        public boolean enabled = true;
        public boolean cavernsEnabled = true;
        public boolean skyIslandsEnabled = true;
        public int portalCooldownTicks = 80;
    }

    public static class ResourcePackConfig {
        public boolean enabled = true;
        public String host = "localhost";
        public int port = 8766;
        public boolean required = false;
        public String prompt = "Установите встроенный ресурспак GRWM для кастомных порталов и предметов измерений.";
    }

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
        public boolean allowCrawlMovement = false;
        public boolean standOnDamage = true;
        public String notOnGroundMessage = "&cНужно стоять на твёрдом блоке, чтобы лечь.";
        public String cannotLayHereMessage = "&cЗдесь нельзя лечь.";
    }

    public static class ChatConfig {
        public boolean enabled = true;
        public boolean showPlayerHead = true;
        public boolean showHeadHat = true;

        // Local & Global chat
        public boolean localChatEnabled = true;
        public double localRadius = 256.0;
        public String globalPrefix = "!";
        public String localFormat = "%head% &7[L] &#E2E8F0%player%&8: &f%message%";
        public String localOpFormat = "%head% &7[L] &#FFAA00&l[Admin] &f%player%&8: &f%message%";
        public String globalFormat = "%head% &#38BDF8[G] &#E2E8F0%player%&8: &f%message%";
        public String globalOpFormat = "%head% &#38BDF8[G] &#FFAA00&l[Admin] &f%player%&8: &f%message%";
        public String nobodyHeardMessage = "&7&oВас никто не услышал...";

        // Private messages (/msg, /r)
        public boolean privateMessagesEnabled = true;
        public String pmSendFormat = "&8[&dЛС &7→ %target_head% &f%target%&8] &f%message%";
        public String pmReceiveFormat = "&8[%sender_head% &f%sender% &7→ &dЛС&8] &f%message%";
        public boolean pmSound = true;
        public String pmNoReplyTargetMessage = "&cНекому ответить. Сначала напишите игроку через /msg.";
        public String pmSelfMessage = "&cНельзя отправить сообщение самому себе.";

        // Mentions (@Name)
        public boolean mentionsEnabled = true;
        public String mentionFormat = "&#FACC15&l@%player%";
        public boolean mentionSound = true;

        public boolean allowOpColorCodes = true;
        public boolean allowPlayerColorCodes = false;
    }

    public static class MessagesConfig {
        public boolean enabled = true;
        public boolean showPlayerHead = true;
        public boolean showHeadHat = true;
        public String joinFormat = "%head% &a+ &f%player% &7зашёл на сервер";
        public String leaveFormat = "%head% &c- &f%player% &7вышел с сервера";
        public String deathFormat = "%head% &c☠ &7%death_message%";
    }

    public static class EmojiConfig {
        public boolean enabled = true;
        public String listHeader = "&8━━━━━━ &b&lЭмодзи &7(кликни, чтобы вставить) &8━━━━━━";
        public Map<String, String> emojis = defaultEmojis();

        public static Map<String, String> defaultEmojis() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put(":heart:", "&f❤");
            map.put(":love:", "&f♡");
            map.put(":star:", "&f★");
            map.put(":star2:", "&f☆");
            map.put(":smile:", "&f☺");
            map.put(":sad:", "&f☹");
            map.put(":fire:", "&f🔥");
            map.put(":snow:", "&f❄");
            map.put(":sun:", "&f☀");
            map.put(":cloud:", "&f☁");
            map.put(":bolt:", "&f⚡");
            map.put(":skull:", "&f☠");
            map.put(":sword:", "&f⚔");
            map.put(":pickaxe:", "&f⛏");
            map.put(":bow:", "&f🏹");
            map.put(":check:", "&f✔");
            map.put(":cross:", "&f✘");
            map.put(":warn:", "&f⚠");
            map.put(":music:", "&f♫");
            map.put(":note:", "&f♪");
            map.put(":diamond:", "&f♦");
            map.put(":spade:", "&f♠");
            map.put(":club:", "&f♣");
            map.put(":inf:", "&f∞");
            map.put(":shrug:", "&f¯\\_(ツ)_/¯");
            map.put(":gg:", "&fGG");
            return map;
        }
    }

    public static class ItemFrameConfig {
        public boolean enabled = true;
        public boolean requireItemInside = true;
        public boolean damageShears = true;
        public boolean revealWhenEmpty = true;
        public String madeInvisibleMessage = "&aРамка стала невидимой.";
        public String madeVisibleMessage = "&7Рамка снова видима.";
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

    public static class MotdConfig {
        public boolean enabled = true;
        public List<MotdEntry> entries = List.of(
                new MotdEntry(
                        "<gradient:#38BDF8:#818CF8>&lGRWM SERVER</gradient> &8| &fMinecraft 26.4",
                        "&7Ванильный Fabric сервер &8• &aЗаходи играть!"
                )
        );
    }

    public static class MotdEntry {
        public String line1 = "";
        public String line2 = "";

        public MotdEntry() {
        }

        public MotdEntry(String line1, String line2) {
            this.line1 = line1;
            this.line2 = line2;
        }
    }

    public static class ArmorStandConfig {
        public boolean enabled = true;
        public boolean spawnWithArms = true;
        public boolean enableGuiEditor = true;
        public double minScale = 0.5;
        public double maxScale = 2.0;
        public double scaleStep = 0.1;
        public float defaultAngleStep = 15.0f;
        public float fineAngleStep = 5.0f;
        public String guiTitle = "&8Редактор арморстенда";
        public String alreadyBeingEditedMessage = "&cЭтот арморстенд уже редактирует другой игрок.";
        public String noPermissionMessage = "&cВы не можете редактировать этот арморстенд.";
    }

    public static class CraftsConfig {
        public boolean enabled = true;
        public String webHost = "localhost";
        public int webPort = 8765;
        public int sessionTimeoutMinutes = 30;
        public String iconCdnBase = "https://raw.githubusercontent.com/InventivetalentDev/minecraft-assets/1.21.4/assets/minecraft/textures";
    }

    public static class FletchingConfig {
        public boolean enabled = true;
        public String guiTitle = "&8Стол лучника • Улучшение лука";
        // Steep XP level cost scaling: baseCost + existingEnchantCount * perExistingEnchant + totalEnchantLevels * perExistingLevel + nextLevel * perTargetLevel
        public int baseXpCost = 25;
        public int perExistingEnchantCost = 10;
        public int perExistingLevelCost = 6;
        public int perTargetLevelCost = 12;

        // Combat parameters
        public double lightningChanceLevel1 = 0.5;
        public double lightningChanceLevel2 = 1.0;
        public float accuracySpeedBonusPerLevel = 0.15f;
        public int frostTicksBase = 160;
        public int frostTicksPerLevel = 100;
        public int frostSlownessDurationTicks = 100;

        // World loot generation for enchanted books
        public boolean generateBooksInLoot = true;
        public float lootBookChance = 0.12f;
    }

    public static GrwmConfig load() {
        GrwmConfig cfg = new GrwmConfig();
        cfg.modules = loadSection("modules.json", ModulesConfig.class, ModulesConfig::new);
        cfg.sit = loadSection("sit.json", SitConfig.class, SitConfig::new);
        cfg.lay = loadSection("lay.json", LayConfig.class, LayConfig::new);
        cfg.chat = loadSection("chat.json", ChatConfig.class, ChatConfig::new);
        cfg.messages = loadSection("messages.json", MessagesConfig.class, MessagesConfig::new);
        cfg.emojis = loadSection("emojis.json", EmojiConfig.class, EmojiConfig::new);
        cfg.itemFrame = loadSection("itemframe.json", ItemFrameConfig.class, ItemFrameConfig::new);
        cfg.tab = loadSection("tab.json", TabConfig.class, TabConfig::new);
        cfg.motd = loadSection("motd.json", MotdConfig.class, MotdConfig::new);
        cfg.armorStand = loadSection("armorstand.json", ArmorStandConfig.class, ArmorStandConfig::new);
        cfg.crafts = loadSection("crafts.json", CraftsConfig.class, CraftsConfig::new);
        cfg.fletching = loadSection("fletching.json", FletchingConfig.class, FletchingConfig::new);
        cfg.ancientEnchants = loadSection("ancient_enchants.json", AncientEnchantsConfig.class, AncientEnchantsConfig::new);
        cfg.mobs = loadSection("mobs.json", MobsConfig.class, MobsConfig::new);
        cfg.bosses = loadSection("bosses.json", BossesConfig.class, BossesConfig::new);
        cfg.events = loadSection("events.json", EventsConfig.class, EventsConfig::new);
        cfg.biomeHud = loadSection("biome_hud.json", BiomeHudConfig.class, BiomeHudConfig::new);
        cfg.weather = loadSection("weather.json", WeatherConfig.class, WeatherConfig::new);
        cfg.dimensions = loadSection("dimensions.json", DimensionsConfig.class, DimensionsConfig::new);
        cfg.resourcePack = loadSection("resource_pack.json", ResourcePackConfig.class, ResourcePackConfig::new);

        cfg.normalize();
        cfg.applyModuleToggles();
        cfg.saveAll();
        return cfg;
    }

    private void applyModuleToggles() {
        if (!ModulesConfig.isOn(modules.sit)) sit.enabled = false;
        if (!ModulesConfig.isOn(modules.lay)) lay.enabled = false;
        if (!ModulesConfig.isOn(modules.chat)) chat.enabled = false;
        if (!ModulesConfig.isOn(modules.messages)) messages.enabled = false;
        if (!ModulesConfig.isOn(modules.emojis)) emojis.enabled = false;
        if (!ModulesConfig.isOn(modules.itemFrame)) itemFrame.enabled = false;
        if (!ModulesConfig.isOn(modules.tab)) tab.enabled = false;
        if (!ModulesConfig.isOn(modules.motd)) motd.enabled = false;
        if (!ModulesConfig.isOn(modules.armorStand)) armorStand.enabled = false;
        if (!ModulesConfig.isOn(modules.crafts)) crafts.enabled = false;
        if (!ModulesConfig.isOn(modules.fletching)) fletching.enabled = false;
        if (!ModulesConfig.isOn(modules.ancientEnchants)) ancientEnchants.enabled = false;
        if (!ModulesConfig.isOn(modules.adaptiveMobs)) mobs.enabled = false;
        if (!ModulesConfig.isOn(modules.bosses)) bosses.enabled = false;
        if (!ModulesConfig.isOn(modules.events)) events.enabled = false;
        if (!ModulesConfig.isOn(modules.biomeHud)) biomeHud.enabled = false;
        if (!ModulesConfig.isOn(modules.weather)) weather.enabled = false;
        if (!ModulesConfig.isOn(modules.dimensions)) dimensions.enabled = false;
        // modules.json is the single source of truth for resourcePack enable/disable
        resourcePack.enabled = ModulesConfig.isOn(modules.resourcePack);
    }

    private void normalize() {
        if (chat.localRadius < 0) chat.localRadius = 256.0;
        if (chat.globalPrefix == null || chat.globalPrefix.isEmpty()) chat.globalPrefix = "!";
        if (emojis.emojis == null) emojis.emojis = EmojiConfig.defaultEmojis();

        if (tab.header == null) tab.header = List.of();
        if (tab.footer == null) tab.footer = List.of();
        if (tab.playerOverrides == null) tab.playerOverrides = new LinkedHashMap<>();
        if (tab.updateIntervalTicks < 5) tab.updateIntervalTicks = 5;

        if (motd.entries == null) motd.entries = List.of();

        if (armorStand.minScale < 0.25) armorStand.minScale = 0.25;
        if (armorStand.maxScale > 3.0) armorStand.maxScale = 3.0;
        if (armorStand.minScale > armorStand.maxScale) {
            armorStand.minScale = 0.5;
            armorStand.maxScale = 2.0;
        }
        if (armorStand.scaleStep <= 0.01) armorStand.scaleStep = 0.1;
        if (armorStand.defaultAngleStep <= 0.0f) armorStand.defaultAngleStep = 15.0f;
        if (armorStand.fineAngleStep <= 0.0f) armorStand.fineAngleStep = 5.0f;

        if (crafts.webHost == null || crafts.webHost.isBlank()) crafts.webHost = "localhost";
        if (crafts.webPort < 1024 || crafts.webPort > 65535) crafts.webPort = 8765;
        if (crafts.sessionTimeoutMinutes < 5) crafts.sessionTimeoutMinutes = 30;
    }

    public void saveAll() {
        saveSection("modules.json", modules);
        saveSection("sit.json", sit);
        saveSection("lay.json", lay);
        saveSection("chat.json", chat);
        saveSection("messages.json", messages);
        saveSection("emojis.json", emojis);
        saveSection("itemframe.json", itemFrame);
        saveSection("tab.json", tab);
        saveSection("motd.json", motd);
        saveSection("armorstand.json", armorStand);
        saveSection("crafts.json", crafts);
        saveSection("fletching.json", fletching);
        saveSection("ancient_enchants.json", ancientEnchants);
        saveSection("mobs.json", mobs);
        saveSection("bosses.json", bosses);
        saveSection("events.json", events);
        saveSection("biome_hud.json", biomeHud);
        saveSection("weather.json", weather);
        saveSection("dimensions.json", dimensions);
        saveSection("resource_pack.json", resourcePack);
    }

    private static <T> T loadSection(String fileName, Class<T> type, Supplier<T> defaultSupplier) {
        Path path = CONFIG_DIR.resolve(fileName);
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                T loaded = GSON.fromJson(reader, type);
                if (loaded != null) {
                    return loaded;
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read config {}, using defaults", path, e);
            }
        }
        return defaultSupplier.get();
    }

    private static void saveSection(String fileName, Object section) {
        Path path = CONFIG_DIR.resolve(fileName);
        try {
            Files.createDirectories(CONFIG_DIR);
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                GSON.toJson(section, writer);
            }
        } catch (IOException e) {
            GrwmMod.LOGGER.error("Failed to save config {}", path, e);
        }
    }
}
