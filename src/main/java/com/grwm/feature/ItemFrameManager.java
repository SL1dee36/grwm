package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Invisible Item Frames: Shift + Right Click with Shears on an ItemFrame (or GlowItemFrame)
 * containing an item toggles its invisibility.
 */
public final class ItemFrameManager {
    private ItemFrameManager() {
    }

    public static void register() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND) {
                return InteractionResult.PASS;
            }
            if (!(player instanceof ServerPlayer serverPlayer) || !(entity instanceof ItemFrame frame)) {
                return InteractionResult.PASS;
            }
            if (!serverPlayer.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }

            ItemStack held = serverPlayer.getItemInHand(hand);
            if (!held.is(Items.SHEARS)) {
                return InteractionResult.PASS;
            }

            GrwmConfig.ItemFrameConfig cfg = GrwmMod.getConfig().itemFrame;
            if (!cfg.enabled) {
                return InteractionResult.PASS;
            }
            if (cfg.requireItemInside && frame.getItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            if (frame.isInvulnerable() || !serverPlayer.mayInteract((ServerLevel) world, frame.blockPosition())) {
                return InteractionResult.FAIL;
            }

            boolean nextInvisible = !frame.isInvisible();
            frame.setInvisible(nextInvisible);

            world.playSound(null, frame.blockPosition(), SoundEvents.SHEEP_SHEAR, SoundSource.BLOCKS, 0.7f, nextInvisible ? 1.2f : 0.9f);

            if (cfg.damageShears && !serverPlayer.getAbilities().instabuild) {
                held.hurtAndBreak(1, serverPlayer, EquipmentSlot.MAINHAND);
            }

            String feedback = nextInvisible ? cfg.madeInvisibleMessage : cfg.madeVisibleMessage;
            if (feedback != null && !feedback.isEmpty()) {
                serverPlayer.sendSystemMessage(TextFormatter.format(feedback), true);
            }

            return InteractionResult.SUCCESS;
        });
    }
}
