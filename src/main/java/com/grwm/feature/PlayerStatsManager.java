package com.grwm.feature;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.grwm.GrwmMod;
import com.grwm.boss.BossManager;
import com.grwm.boss.LeviathanItems;
import com.grwm.mobs.AdaptiveMobManager;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.warden.Warden;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-player GRWM mod statistics and displays them in a native Minecraft 26.4 dialog
 * opened from the GRWM pause menu button (/grwmstats).
 */
public final class PlayerStatsManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path STATS_FILE = FabricLoader.getInstance().getConfigDir().resolve("grwm").resolve("player_stats.json");

    public static final class PlayerModStats {
        public int eliteKills = 0;
        public int bossKills = 0;
        public int leviathanKills = 0;
        public int blocksMined = 0;
        public int oresMined = 0;
        public int inlaysApplied = 0;
    }

    private static final Map<UUID, PlayerModStats> STATS = new ConcurrentHashMap<>();

    private PlayerStatsManager() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> load());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> save());

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(source.getEntity() instanceof ServerPlayer sp)) return;
            PlayerModStats st = getOrCreate(sp.getUUID());
            if (entity.entityTags().contains(AdaptiveMobManager.TAG_ELITE)) {
                st.eliteKills++;
            }
            if (entity.entityTags().contains(BossManager.TAG_LEVIATHAN)) {
                st.leviathanKills++;
                st.bossKills++;
            } else if (entity instanceof EnderDragon || entity instanceof WitherBoss || entity instanceof Warden || entity instanceof ElderGuardian) {
                st.bossKills++;
            }
        });

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer sp)) return;
            PlayerModStats st = getOrCreate(sp.getUUID());
            st.blocksMined++;
            if (state.getBlock().toString().contains("ore")) {
                st.oresMined++;
            }
        });
    }

    public static void recordInlay(UUID playerId) {
        getOrCreate(playerId).inlaysApplied++;
    }

    public static PlayerModStats getOrCreate(UUID id) {
        return STATS.computeIfAbsent(id, k -> new PlayerModStats());
    }

    public static void openStatsDialog(ServerPlayer player) {
        PlayerModStats mod = getOrCreate(player.getUUID());
        ServerStatsCounter vanilla = player.getStats();

        int playTicks = vanilla.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
        int totalMinutes = playTicks / (20 * 60);
        int hours = totalMinutes / 60;
        int minutes = totalMinutes % 60;
        int mobKills = vanilla.getValue(Stats.CUSTOM.get(Stats.MOB_KILLS));
        int fishCaught = vanilla.getValue(Stats.CUSTOM.get(Stats.FISH_CAUGHT));
        int deaths = vanilla.getValue(Stats.CUSTOM.get(Stats.DEATHS));

        int gearPower = AdaptiveMobManager.computePlayerPower(player);
        double leviathanPts = LeviathanItems.getUpgradedArmorPoints(player);
        double leviathanResist = Math.round(leviathanPts * GrwmMod.getConfig().bosses.leviathanArmorResistPerPoint * 1000.0) / 10.0;

        Component header = TextFormatter.formatNoItalic(
                "&7Игрок: &f" + player.getName().getString()
                        + "   &8|   &7Версия: &f1.12.0r1-26.4\n"
                        + "&7Автор мода: &#F6C177SL1dee36 (Nazaryan Artem)"
        );

        Component bodyText = TextFormatter.formatNoItalic(
                "&bОбщая статистика:\n"
                        + "&7• Время на сервере: &f" + hours + " ч. " + minutes + " мин.\n"
                        + "&7• Убито мобов: &f" + mobKills + " &8(элитных: &f" + mod.eliteKills + "&8)\n"
                        + "&7• Побеждено боссов: &f" + mod.bossKills + " &8(Левиафан: &b" + mod.leviathanKills + "&8)\n"
                        + "&7• Добыто блоков: &f" + mod.blocksMined + " &8(руд: &f" + mod.oresMined + "&8)\n"
                        + "&7• Поймано рыбы: &f" + fishCaught + "\n"
                        + "&7• Смертей: &f" + deaths + "\n\n"
                        + "&bПрогресс GRWM:\n"
                        + "&7• Сила экипировки: &f" + gearPower + " &8/ 100\n"
                        + "&7• Броня Левиафана: &b" + (int) Math.round(leviathanPts) + " ед. &8(защита " + leviathanResist + "%)\n"
                        + "&7• Применено инкрустаций: &f" + mod.inlaysApplied
        );

        List<DialogBody> bodies = List.of(
                new PlainMessage(header, 340),
                new PlainMessage(bodyText, 360)
        );

        CommonDialogData common = new CommonDialogData(
                TextFormatter.formatNoItalic("&#F6C177GRWM · Статистика"),
                Optional.of(TextFormatter.formatNoItalic("GRWM")),
                true,
                false,
                DialogAction.CLOSE,
                bodies,
                List.of()
        );

        player.openDialog(Holder.direct(new NoticeDialog(common, NoticeDialog.DEFAULT_ACTION)));
    }

    private static void load() {
        STATS.clear();
        if (!Files.exists(STATS_FILE)) return;
        try (Reader r = Files.newBufferedReader(STATS_FILE, StandardCharsets.UTF_8)) {
            Type type = new TypeToken<Map<String, PlayerModStats>>() {}.getType();
            Map<String, PlayerModStats> loaded = GSON.fromJson(r, type);
            if (loaded != null) {
                for (var e : loaded.entrySet()) {
                    try {
                        STATS.put(UUID.fromString(e.getKey()), e.getValue());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            GrwmMod.LOGGER.error("Failed to load player_stats.json", e);
        }
    }

    private static void save() {
        try {
            Files.createDirectories(STATS_FILE.getParent());
            Map<String, PlayerModStats> out = new java.util.LinkedHashMap<>();
            for (var e : STATS.entrySet()) {
                out.put(e.getKey().toString(), e.getValue());
            }
            try (Writer w = Files.newBufferedWriter(STATS_FILE, StandardCharsets.UTF_8)) {
                GSON.toJson(out, w);
            }
        } catch (Exception e) {
            GrwmMod.LOGGER.error("Failed to save player_stats.json", e);
        }
    }
}
