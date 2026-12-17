package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.craft.CraftModels;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomRecipeMatcher;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.feature.PlayerStatsManager;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.ItemCombinerMenuSlotDefinition;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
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

        // 1. Check Destroyer / Executioner / Tomahawk Netherite Upgrade + repair cost scaling (can hit "Too Expensive!")
        if (GrwmMod.getConfig().ancientEnchants.enabled && !left.isEmpty() && !right.isEmpty()) {
            if (grwm$tryTieredAncientUpgrade(left, right, AncientEnchantments.DESTROYER, false)
                    || grwm$tryTieredAncientUpgrade(left, right, AncientEnchantments.EXECUTIONER, true)
                    || grwm$tryTieredAncientUpgrade(left, right, AncientEnchantments.TOMAHAWK, false)) {
                ci.cancel();
                return;
            }
        }

        // 2. Check custom anvil recipes from /cc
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

    private boolean grwm$tryTieredAncientUpgrade(ItemStack left, ItemStack right, ResourceKey<Enchantment> enchKey, boolean isExecutioner) {
        var regs = this.player.registryAccess();
        int curLvl = AncientEnchantments.getLevel(left, regs, enchKey);

        // Check conflict for Executioner (Sharpness / Smite)
        if (isExecutioner && (AncientEnchantments.getLevel(left, regs, Enchantments.SHARPNESS) > 0
                || AncientEnchantments.getLevel(left, regs, Enchantments.SMITE) > 0)) {
            return false;
        }

        // Upgrading lvl 1->2 or 2->3 requires Netherite Upgrade Smithing Template
        if (curLvl >= 1 && curLvl < 3 && right.is(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE)) {
            int nextLvl = curLvl + 1;
            var holderOpt = AncientEnchantments.lookup(regs, enchKey);
            if (holderOpt.isEmpty()) return false;

            int repairCost = left.getOrDefault(DataComponents.REPAIR_COST, 0);
            ItemEnchantments existing = left.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            int baseTierCost = (nextLvl == 2) ? 18 : 28;
            int xpCost = baseTierCost + repairCost + existing.size() * 2;

            // Enforce vanilla anvil "Too Expensive!" cap (40+ levels) in survival so heavily worked/enchanted items can fail
            boolean creative = this.player != null && this.player.getAbilities().instabuild;
            if (!creative && xpCost >= 40) {
                this.resultSlots.setItem(0, ItemStack.EMPTY);
                this.cost.set(xpCost);
                this.repairItemCountCost = 0;
                this.broadcastChanges();
                return true;
            }

            ItemStack result = left.copy();
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(existing);
            mutable.set(holderOpt.get(), nextLvl);
            result.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
            result.set(DataComponents.REPAIR_COST, Math.min(39, repairCost * 2 + 1));

            this.resultSlots.setItem(0, result);
            this.cost.set(xpCost);
            this.repairItemCountCost = 1;
            this.broadcastChanges();
            return true;
        }

        // Block combining two books of Destroyer/Executioner without Netherite Upgrade if already lvl >= 1 on tool
        if (curLvl >= 1 && right.is(Items.ENCHANTED_BOOK) && AncientEnchantments.getStoredLevel(right, regs, enchKey) > 0) {
            this.resultSlots.setItem(0, ItemStack.EMPTY);
            this.cost.set(0);
            this.broadcastChanges();
            return true;
        }

        return false;
    }
}
