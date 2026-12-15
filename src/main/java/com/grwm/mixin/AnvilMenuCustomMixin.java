package com.grwm.mixin;

import com.grwm.craft.CraftModels;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomRecipeMatcher;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.ItemCombinerMenuSlotDefinition;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AnvilMenu.class)
public abstract class AnvilMenuCustomMixin extends ItemCombinerMenu {
    @Shadow
    @Final
    private DataSlot cost;

    @Shadow
    private int repairItemCountCost;

    protected AnvilMenuCustomMixin(MenuType<?> menuType, int syncId, Inventory inv, ContainerLevelAccess access, ItemCombinerMenuSlotDefinition def) {
        super(menuType, syncId, inv, access, def);
    }

    @Inject(method = "createResult", at = @At("HEAD"), cancellable = true)
    private void grwm$matchCustomAnvilRecipe(CallbackInfo ci) {
        ItemStack left = this.inputSlots.getItem(0);
        ItemStack right = this.inputSlots.getItem(1);

        CraftModels.CustomRecipeDef match = CustomRecipeMatcher.matchAnvil(left, right);
        if (match == null) {
            return;
        }

        ItemStack result = CustomItemFactory.buildFromRef(match.result, this.player.registryAccess());
        if (result.isEmpty()) {
            return;
        }

        int consumeRight = match.ingredients.size() >= 2 ? Math.max(1, match.ingredients.get(1).count) : 1;
        this.resultSlots.setItem(0, result);
        this.cost.set(Math.max(1, match.anvilCost));
        this.repairItemCountCost = consumeRight;
        this.broadcastChanges();
        ci.cancel();
    }
}
