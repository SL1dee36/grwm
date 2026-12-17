package com.grwm;

import com.grwm.boss.BossManager;
import com.grwm.config.GrwmConfig;
import com.grwm.craft.CraftModels;
import com.grwm.craft.CraftStorage;
import com.grwm.craft.CraftWebServer;
import com.grwm.craft.CustomCatalogMenu;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomWorkbenchManager;
import com.grwm.dimensions.DimensionPortalManager;
import com.grwm.enchants.AncientLootManager;
import com.grwm.enchants.AxeEnchantManager;
import com.grwm.enchants.PickaxeEnchantManager;
import com.grwm.enchants.SwordEnchantManager;
import com.grwm.events.EventManager;
import com.grwm.events.WeatherManager;
import com.grwm.feature.ArmorStandManager;
import com.grwm.feature.BiomeHudManager;
import com.grwm.feature.ChatManager;
import com.grwm.feature.EmojiManager;
import com.grwm.feature.ItemFrameManager;
import com.grwm.feature.LayManager;
import com.grwm.feature.PlayerStatsManager;
import com.grwm.feature.SitManager;
import com.grwm.feature.TabManager;
import com.grwm.fletching.FletchingTableManager;
import com.grwm.gear.GearInlayManager;
import com.grwm.mobs.AdaptiveMobManager;
import com.grwm.resourcepack.GrwmResourcePackServer;
import com.grwm.util.TextFormatter;
import com.grwm.weapons.CustomWeaponsManager;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.MessageArgument;
import net.minecraft.commands.arguments.TimeArgument;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GrwmMod implements DedicatedServerModInitializer {
    public static final String MOD_ID = "grwm";
    public static final Logger LOGGER = LoggerFactory.getLogger("GRWM");

    private static GrwmConfig config;

    @Override
    public void onInitializeServer() {
        config = GrwmConfig.load();
        CraftStorage.loadAll();
        LOGGER.info("Initializing GRWM Server Mod 1.12.0r1-26.4");

        SitManager.register();
        LayManager.register();
        ChatManager.register();
        TabManager.register();
        ArmorStandManager.register();
        ItemFrameManager.register();
        CustomWorkbenchManager.register();
        CraftWebServer.register();
        FletchingTableManager.register();
        AncientLootManager.register();
        PickaxeEnchantManager.register();
        AxeEnchantManager.register();
        SwordEnchantManager.register();
        BossManager.register();
        AdaptiveMobManager.register();
        EventManager.register();
        BiomeHudManager.register();
        WeatherManager.register();
        GrwmResourcePackServer.register();
        DimensionPortalManager.register();
        CustomWeaponsManager.register();
        GearInlayManager.register();
        PlayerStatsManager.register();

        registerCommands();
    }

    public static GrwmConfig getConfig() {
        if (config == null) {
            config = GrwmConfig.load();
        }
        return config;
    }

    public static void reloadConfig() {
        config = GrwmConfig.load();
        CraftStorage.loadAll();
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("sit")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        return SitManager.toggleSit(player) ? 1 : 0;
                    }));

            dispatcher.register(Commands.literal("lay")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        return LayManager.toggleLay(player) ? 1 : 0;
                    }));

            // Replace vanilla /msg, /tell, /w cleanly so CommandBox sees no dangling redirects
            dispatcher.getRoot().getChildren().removeIf(node ->
                    node.getName().equals("msg") || node.getName().equals("tell") || node.getName().equals("w"));
            var msgNode = dispatcher.register(Commands.literal("msg")
                    .then(Commands.argument("target", EntityArgument.player())
                            .then(Commands.argument("message", MessageArgument.message())
                                    .executes(ctx -> {
                                        ServerPlayer sender = ctx.getSource().getPlayerOrException();
                                        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                        String text = MessageArgument.getMessage(ctx, "message").getString();
                                        return ChatManager.sendPrivateMessage(sender, target, text);
                                    }))));
            dispatcher.register(Commands.literal("tell").redirect(msgNode));
            dispatcher.register(Commands.literal("w").redirect(msgNode));

            dispatcher.register(Commands.literal("r")
                    .then(Commands.argument("message", MessageArgument.message())
                            .executes(ctx -> {
                                ServerPlayer sender = ctx.getSource().getPlayerOrException();
                                String text = MessageArgument.getMessage(ctx, "message").getString();
                                return ChatManager.replyPrivateMessage(sender, text);
                            })));

            dispatcher.register(Commands.literal("emojis")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        EmojiManager.sendEmojiList(player);
                        return 1;
                    }));

            dispatcher.register(Commands.literal("emoji")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        EmojiManager.sendEmojiList(player);
                        return 1;
                    }));

            dispatcher.register(Commands.literal("grwmstats")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        PlayerStatsManager.openStatsDialog(player);
                        return 1;
                    }));

            // /cc — Admin Custom Crafts Web Editor & Management
            dispatcher.register(Commands.literal("cc")
                    .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_ADMIN)))
                    .executes(ctx -> {
                        ServerPlayer admin = ctx.getSource().getPlayerOrException();
                        CraftWebServer.openForAdmin(admin);
                        return 1;
                    })
                    .then(Commands.literal("reload")
                            .executes(ctx -> {
                                CraftWebServer.reloadAllAndSync(ctx.getSource().getServer());
                                ctx.getSource().sendSuccess(
                                        () -> TextFormatter.format("&a[GRWM] Крафты обновлены! Предметов: &f"
                                                + CraftStorage.getItems().size()
                                                + "&a, верстаков: &f" + CraftStorage.getWorkbenches().size()
                                                + "&a, рецептов: &f" + CraftStorage.getRecipes().size()),
                                        true
                                );
                                return 1;
                            }))
                    .then(Commands.literal("catalog")
                            .executes(ctx -> {
                                ServerPlayer admin = ctx.getSource().getPlayerOrException();
                                CustomCatalogMenu.open(admin);
                                return 1;
                            }))
                    .then(Commands.literal("stop")
                            .executes(ctx -> {
                                CraftWebServer.stopServer("manual /cc stop");
                                ctx.getSource().sendSuccess(
                                        () -> TextFormatter.format("&7[GRWM] Веб-сервер редактора крафтов остановлен."),
                                        true
                                );
                                return 1;
                            }))
                    .then(Commands.literal("give")
                            .then(Commands.argument("id", IdentifierArgument.id())
                                    .executes(ctx -> {
                                        ServerPlayer admin = ctx.getSource().getPlayerOrException();
                                        Identifier raw = IdentifierArgument.getId(ctx, "id");
                                        String id = raw.getPath();
                                        CraftModels.CustomItemDef itemDef = CraftStorage.getItem(id);
                                        if (itemDef != null) {
                                            ItemStack stack = CustomItemFactory.buildCustomItem(itemDef, 1, admin.registryAccess());
                                            admin.getInventory().add(stack);
                                            admin.sendSystemMessage(TextFormatter.format("&aВыдан кастомный предмет: &f" + id));
                                            return 1;
                                        }
                                        CraftModels.WorkbenchDef wbDef = CraftStorage.getWorkbench(id);
                                        if (wbDef != null) {
                                            ItemStack stack = CustomItemFactory.buildWorkbenchItem(wbDef, 1);
                                            admin.getInventory().add(stack);
                                            admin.sendSystemMessage(TextFormatter.format("&aВыдан кастомный верстак: &f" + id));
                                            return 1;
                                        }
                                        admin.sendSystemMessage(TextFormatter.format("&cНе найден предмет или верстак с ID: &f" + id));
                                        return 0;
                                    })))
                    .then(Commands.literal("open")
                            .then(Commands.argument("id", IdentifierArgument.id())
                                    .executes(ctx -> {
                                        ServerPlayer admin = ctx.getSource().getPlayerOrException();
                                        String id = IdentifierArgument.getId(ctx, "id").getPath();
                                        CraftModels.WorkbenchDef wbDef = CraftStorage.getWorkbench(id);
                                        if (wbDef == null) {
                                            admin.sendSystemMessage(TextFormatter.format("&cВерстак не найден: &f" + id));
                                            return 0;
                                        }
                                        CustomWorkbenchManager.openWorkbench(admin, wbDef);
                                        return 1;
                                    }))));

            // Extend /weather with custom GRWM weather conditions + clear/rain/thunder
            dispatcher.getRoot().getChildren().removeIf(node -> node.getName().equals("weather"));
            dispatcher.register(Commands.literal("weather")
                    .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_ADMIN)))
                    .then(Commands.literal("clear")
                            .executes(ctx -> {
                                WeatherManager.clearWeather(ctx.getSource().getServer(), true);
                                ctx.getSource().sendSuccess(() -> TextFormatter.format("&aУстановлена ясная погода."), true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int ticks = IntegerArgumentType.getInteger(ctx, "duration");
                                        WeatherManager.clearWeather(ctx.getSource().getServer(), true);
                                        var ow = ctx.getSource().getServer().getLevel(net.minecraft.world.level.Level.OVERWORLD);
                                        if (ow != null) ow.getWeatherData().setClearWeatherTime(ticks);
                                        ctx.getSource().sendSuccess(() -> TextFormatter.format("&aУстановлена ясная погода."), true);
                                        return 1;
                                    })))
                    .then(Commands.literal("rain")
                            .executes(ctx -> {
                                WeatherManager.clearWeather(ctx.getSource().getServer(), false);
                                var ow = ctx.getSource().getServer().getLevel(net.minecraft.world.level.Level.OVERWORLD);
                                if (ow != null) {
                                    var wd = ow.getWeatherData();
                                    wd.setClearWeatherTime(0);
                                    wd.setRaining(true);
                                    wd.setRainTime(6000);
                                    wd.setThundering(false);
                                }
                                ctx.getSource().sendSuccess(() -> TextFormatter.format("&bУстановлен дождь."), true);
                                return 1;
                            }))
                    .then(Commands.literal("thunder")
                            .executes(ctx -> {
                                WeatherManager.clearWeather(ctx.getSource().getServer(), false);
                                var ow = ctx.getSource().getServer().getLevel(net.minecraft.world.level.Level.OVERWORLD);
                                if (ow != null) {
                                    var wd = ow.getWeatherData();
                                    wd.setClearWeatherTime(0);
                                    wd.setRaining(true);
                                    wd.setRainTime(6000);
                                    wd.setThundering(true);
                                    wd.setThunderTime(6000);
                                }
                                ctx.getSource().sendSuccess(() -> TextFormatter.format("&7Установлена гроза."), true);
                                return 1;
                            }))
                    .then(Commands.literal("acid_rain")
                            .executes(ctx -> {
                                WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.ACID_RAIN, 180, true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int sec = Math.max(10, IntegerArgumentType.getInteger(ctx, "duration") / 20);
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.ACID_RAIN, sec, true);
                                        return 1;
                                    })))
                    .then(Commands.literal("blizzard")
                            .executes(ctx -> {
                                WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.BLIZZARD, 180, true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int sec = Math.max(10, IntegerArgumentType.getInteger(ctx, "duration") / 20);
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.BLIZZARD, sec, true);
                                        return 1;
                                    })))
                    .then(Commands.literal("sandstorm")
                            .executes(ctx -> {
                                WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.SANDSTORM, 180, true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int sec = Math.max(10, IntegerArgumentType.getInteger(ctx, "duration") / 20);
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.SANDSTORM, sec, true);
                                        return 1;
                                    })))
                    .then(Commands.literal("meteor_shower")
                            .executes(ctx -> {
                                WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.METEOR_SHOWER, 180, true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int sec = Math.max(10, IntegerArgumentType.getInteger(ctx, "duration") / 20);
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.METEOR_SHOWER, sec, true);
                                        return 1;
                                    })))
                    .then(Commands.literal("windstorm")
                            .executes(ctx -> {
                                WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.WINDSTORM, 180, true);
                                return 1;
                            })
                            .then(Commands.argument("duration", TimeArgument.time(1))
                                    .executes(ctx -> {
                                        int sec = Math.max(10, IntegerArgumentType.getInteger(ctx, "duration") / 20);
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.WINDSTORM, sec, true);
                                        return 1;
                                    }))));

            dispatcher.register(Commands.literal("grwm")
                    .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_ADMIN)))
                    .then(Commands.literal("reload")
                            .executes(ctx -> {
                                reloadConfig();
                                TabManager.updateAll(ctx.getSource().getServer());
                                CraftWebServer.reloadAllAndSync(ctx.getSource().getServer());
                                GrwmResourcePackServer.startIfEnabled();
                                ctx.getSource().sendSuccess(
                                        () -> TextFormatter.format("&a[GRWM] Все конфиги и крафты перезагружены (config/grwm/*.json)."),
                                        true
                                );
                                return 1;
                            }))
                    .then(Commands.literal("boss")
                            .then(Commands.literal("spawn")
                                    .then(Commands.literal("leviathan")
                                            .executes(ctx -> {
                                                ServerPlayer admin = ctx.getSource().getPlayerOrException();
                                                BossManager.spawnLeviathan(admin.level(), admin.position().add(0.0, 2.0, 0.0));
                                                ctx.getSource().sendSuccess(
                                                        () -> TextFormatter.format("&b[GRWM] Левиафан призван!"),
                                                        true
                                                );
                                                return 1;
                                            }))))
                    .then(Commands.literal("event")
                            .then(Commands.literal("start")
                                    .then(Commands.literal("blood_moon")
                                            .executes(ctx -> {
                                                EventManager.startBloodMoon(ctx.getSource().getServer(), true);
                                                return 1;
                                            }))
                                    .then(Commands.literal("meteor")
                                            .executes(ctx -> {
                                                var pos = EventManager.spawnMeteor(ctx.getSource().getServer());
                                                if (pos != null) {
                                                    ctx.getSource().sendSuccess(
                                                            () -> TextFormatter.format("&a[GRWM] Метеорит призван на " + pos.getX() + " " + pos.getY() + " " + pos.getZ()),
                                                            true
                                                    );
                                                }
                                                return 1;
                                            })))
                            .then(Commands.literal("stop")
                                    .executes(ctx -> {
                                        EventManager.stopBloodMoon(ctx.getSource().getServer(), true);
                                        ctx.getSource().sendSuccess(
                                                () -> TextFormatter.format("&7[GRWM] Активные ивенты остановлены."),
                                                true
                                        );
                                        return 1;
                                    })))
                    .then(Commands.literal("weather")
                            .then(Commands.literal("acid_rain")
                                    .executes(ctx -> {
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.ACID_RAIN, 180, true);
                                        return 1;
                                    }))
                            .then(Commands.literal("blizzard")
                                    .executes(ctx -> {
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.BLIZZARD, 180, true);
                                        return 1;
                                    }))
                            .then(Commands.literal("sandstorm")
                                    .executes(ctx -> {
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.SANDSTORM, 180, true);
                                        return 1;
                                    }))
                            .then(Commands.literal("meteor_shower")
                                    .executes(ctx -> {
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.METEOR_SHOWER, 180, true);
                                        return 1;
                                    }))
                            .then(Commands.literal("windstorm")
                                    .executes(ctx -> {
                                        WeatherManager.startWeather(ctx.getSource().getServer(), WeatherManager.CustomWeather.WINDSTORM, 180, true);
                                        return 1;
                                    }))
                            .then(Commands.literal("clear")
                                    .executes(ctx -> {
                                        WeatherManager.clearWeather(ctx.getSource().getServer(), true);
                                        return 1;
                                    }))));
        });
    }
}
