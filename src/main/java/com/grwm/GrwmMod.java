package com.grwm;

import com.grwm.config.GrwmConfig;
import com.grwm.feature.ArmorStandManager;
import com.grwm.feature.ChatManager;
import com.grwm.feature.EmojiManager;
import com.grwm.feature.ItemFrameManager;
import com.grwm.feature.LayManager;
import com.grwm.feature.SitManager;
import com.grwm.feature.TabManager;
import com.grwm.util.TextFormatter;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.MessageArgument;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GrwmMod implements DedicatedServerModInitializer {
    public static final String MOD_ID = "grwm";
    public static final Logger LOGGER = LoggerFactory.getLogger("GRWM");

    private static GrwmConfig config;

    @Override
    public void onInitializeServer() {
        config = GrwmConfig.load();
        LOGGER.info("Initializing GRWM Server Mod 1.2.0-26.4");

        SitManager.register();
        LayManager.register();
        ChatManager.register();
        TabManager.register();
        ArmorStandManager.register();
        ItemFrameManager.register();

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

            dispatcher.register(Commands.literal("grwm")
                    .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_ADMIN)))
                    .then(Commands.literal("reload")
                            .executes(ctx -> {
                                reloadConfig();
                                TabManager.updateAll(ctx.getSource().getServer());
                                ctx.getSource().sendSuccess(
                                        () -> TextFormatter.format("&a[GRWM] Конфиги перезагружены (config/grwm/*.json)."),
                                        true
                                );
                                return 1;
                            })));
        });
    }
}
