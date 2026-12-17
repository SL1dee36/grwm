package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.boss.LeviathanItems;
import com.grwm.craft.CraftModels;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomRecipeMatcher;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.feature.PlayerStatsManager;
import com.grwm.gear.GearInlayManager;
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

        // 0. Check Leviathan Upgrade on top of ANY armor piece
        if (GrwmMod.getConfig().bosses.enabled
                && LeviathanItems.isArmorPiece(left)
                && !LeviathanItems.hasLeviathanUpgrade(left)
                && LeviathanItems.isLeviathanItem(right, LeviathanItems.ID_UPGRADE)) {
            ItemStack upgraded = LeviathanItems.applyUpgradeToArmor(left);
            this.resultSlots.setItem(0, upgraded);
            this.cost.set(Math.max(1, GrwmMod.getConfig().bosses.leviathanUpgradeAnvilCost));
            this.repairItemCountCost = 1;
            this.broadcastChanges();
            ci.cancel();
            return;
        }

        // 1. Check Destroyer / Executioner Netherite Upgrade + x2 XP scaling
        if (GrwmMod.getConfig().ancientEnchants.enabled && !left.isEmpty() && !right.isEmpty()) {
            if (grwm$tryTieredAncientUpgrade(left, right, AncientEnchantments.DESTROYER, false)
                    || grwm$tryTieredAncientUpgrade(left, right, AncientEnchantments.EXECUTIONER, true)) {
                ci.cancel();
                return;
            }
        }

        // 1.5 Check Anvil Inlay Upgrade (Diamond, Obsidian, Emerald, Quartz, Redstone, Amethyst)
        if (!left.isEmpty() && !right.isEmpty() && GearInlayManager.canApplyInlay(left, right)) {
            boolean vanillaDiamondRepair = left.isDamaged() && right.is(Items.DIAMOND) && left.getItem().toString().contains("diamond");
            if (!vanillaDiamondRepair) {
                GearInlayManager.InlayType inlay = GearInlayManager.InlayType.fromStack(right);
                if (inlay != null) {
                    ItemStack inlaid = GearInlayManager.applyInlay(left, inlay);
                    if (this.player != null) {
                        PlayerStatsManager.recordInlay(this.player.getUUID());
                    }
                    this.resultSlots.setItem(0, inlaid);
                    this.cost.set(GearInlayManager.ANVIL_XP_COST);
                    this.repairItemCountCost = 1;
                    this.broadcastChanges();
                    ci.cancel();
                    return;
                }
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

            ItemStack result = left.copy();
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(result.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY));
            mutable.set(holderOpt.get(), nextLvl);
            result.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());

            // x2 XP cost each tier: lvl 2 = base*2 (30), lvl 3 = base*4 (60)
            int base = GrwmMod.getConfig().ancientEnchants.anvilTierBaseXp;
            int xpCost = base * (1 << (nextLvl - 1));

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
