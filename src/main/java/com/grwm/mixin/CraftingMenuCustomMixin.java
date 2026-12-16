package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.boss.LeviathanItems;
import com.grwm.dimensions.DimensionItems;
import com.grwm.weapons.CustomWeaponsManager;
import com.grwm.craft.CraftModels;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomRecipeMatcher;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(CraftingMenu.class)
public abstract class CraftingMenuCustomMixin {
    @Inject(method = "slotChangedCraftingGrid", at = @At("HEAD"), cancellable = true)
    private static void grwm$matchCustomCrafting(
            AbstractContainerMenu menu,
            ServerLevel level,
            Player player,
            CraftingContainer craftSlots,
            ResultContainer resultSlots,
            RecipeHolder<CraftingRecipe> hint,
            CallbackInfo ci
    ) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        int width = craftSlots.getWidth();
        int height = craftSlots.getHeight();
        List<ItemStack> grid = new ArrayList<>(width * height);
        for (int i = 0; i < width * height; i++) {
            grid.add(craftSlots.getItem(i));
        }

        ItemStack result = ItemStack.EMPTY;

        // Built-in Leviathan Upgrade & Cavern Dimension 3x3 recipes
        if (GrwmMod.getConfig().bosses.enabled && LeviathanItems.matchesUpgradeRecipe(width, height, grid)) {
            result = LeviathanItems.createUpgrade(1);
        } else if (GrwmMod.getConfig().dimensions.enabled && DimensionItems.matchesCavernFrameRecipe(width, height, grid)) {
            result = DimensionItems.createCavernFrame(2);
        } else if (GrwmMod.getConfig().dimensions.enabled && DimensionItems.matchesCavernTabletRecipe(width, height, grid)) {
            result = DimensionItems.createCavernTablet(2);
        } else if (CustomWeaponsManager.matchesCrimsonRecipe(width, height, grid)) {
            result = CustomWeaponsManager.createCrimsonBlade();
        } else if (CustomWeaponsManager.matchesAbyssRecipe(width, height, grid)) {
            result = CustomWeaponsManager.createAbyssBlade();
        } else {
            CraftModels.CustomRecipeDef match = CustomRecipeMatcher.matchGrid("crafting_3x3", "", width, height, grid);
            if (match == null) {
                return;
            }
            result = CustomItemFactory.buildFromRef(match.result, level.registryAccess());
        }

        if (result.isEmpty()) {
            return;
        }

        resultSlots.setItem(0, result);
        menu.setRemoteSlot(0, result);
        serverPlayer.connection.send(new ClientboundContainerSetSlotPacket(
                menu.containerId,
                menu.incrementStateId(),
                0,
                result
        ));
        ci.cancel();
    }
}
