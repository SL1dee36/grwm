package com.grwm.boss;

import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom items for the Leviathan boss & armor upgrade system:
 * - Leviathan Scale Fragment (drops from Leviathan)
 * - Leviathan Meat (restores 6 hunger + 5.0 saturation)
 * - Leviathan Upgrade (crafted from 4 Scales + 4 Diamonds + 1 Heart of the Sea;
 *   applied in Anvil on top of ANY armor piece, even already upgraded/enchanted!)
 */
public final class LeviathanItems {
    public static final String TAG_LEVIATHAN_ITEM = "grwm_leviathan_item";
    public static final String TAG_LEVIATHAN_ARMOR = "grwm_leviathan_armor";

    public static final String ID_SCALE = "leviathan_scale";
    public static final String ID_MEAT = "leviathan_meat";
    public static final String ID_UPGRADE = "leviathan_upgrade";

    private LeviathanItems() {
    }

    public static ItemStack createScale(int count) {
        ItemStack stack = new ItemStack(Items.PRISMARINE_SHARD, Math.max(1, count));
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bФрагмент чешуи Левиафана"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Трофей, добытый с морского Левиафана."),
                TextFormatter.formatNoItalic("&bИспользуется для крафта Улучшения Левиафана.")
        )));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        tagItem(stack, ID_SCALE);
        TooltipBadges.apply(stack, TooltipBadges.Category.LEVIATHAN);
        return stack;
    }

    public static ItemStack createMeat(int count) {
        ItemStack stack = new ItemStack(Items.COOKED_SALMON, Math.max(1, count));
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bМясо Левиафана"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Деликатес глубин океана."),
                TextFormatter.formatNoItalic("&aВосстанавливает 6 голода и 5 сытости.")
        )));
        stack.set(DataComponents.FOOD, new FoodProperties(6, 5.0f, false));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        tagItem(stack, ID_MEAT);
        TooltipBadges.apply(stack, TooltipBadges.Category.LEVIATHAN);
        return stack;
    }

    public static ItemStack createUpgrade(int count) {
        ItemStack stack = new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, Math.max(1, count));
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bУлучшение Левиафана"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Накладывается в наковальне поверх &fлюбой брони&7."),
                TextFormatter.formatNoItalic("&b• +1.2% сопротивления всему урону за каждую ед. брони"),
                TextFormatter.formatNoItalic("&d• +1.5% шанс за ед. брони: Замедление 10с + Шипы атакующему")
        )));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        tagItem(stack, ID_UPGRADE);
        TooltipBadges.apply(stack, TooltipBadges.Category.LEVIATHAN);
        return stack;
    }

    public static boolean isLeviathanItem(ItemStack stack, String id) {
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        return id.equals(data.copyTag().getStringOr(TAG_LEVIATHAN_ITEM, ""));
    }

    public static boolean isArmorPiece(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable == null) return false;
        EquipmentSlot slot = equippable.slot();
        return slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
                || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET;
    }

    public static boolean hasLeviathanUpgrade(ItemStack armor) {
        if (armor.isEmpty()) return false;
        CustomData data = armor.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBooleanOr(TAG_LEVIATHAN_ARMOR, false);
    }

    public static ItemStack applyUpgradeToArmor(ItemStack armor) {
        ItemStack out = armor.copy();
        CustomData existing = out.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = existing != null ? existing.copyTag() : new CompoundTag();
        tag.putBoolean(TAG_LEVIATHAN_ARMOR, true);
        out.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        ItemLore oldLore = out.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        List<Component> lines = new ArrayList<>(oldLore.lines());
        lines.add(TextFormatter.formatNoItalic("&b✦ Улучшение Левиафана"));
        out.set(DataComponents.LORE, new ItemLore(lines));
        return out;
    }

    /**
     * Sums the armor defense points contributed by all worn armor pieces that carry the Leviathan Upgrade.
     */
    public static double getUpgradedArmorPoints(LivingEntity entity) {
        double total = 0.0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack piece = entity.getItemBySlot(slot);
            if (!hasLeviathanUpgrade(piece)) continue;
            total += getPieceArmorPoints(piece);
        }
        return total;
    }

    private static double getPieceArmorPoints(ItemStack piece) {
        ItemAttributeModifiers mods = piece.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double pts = 0.0;
        for (var entry : mods.modifiers()) {
            if (entry.attribute().equals(Attributes.ARMOR)) {
                pts += entry.modifier().amount();
            }
        }
        return pts > 0 ? pts : 2.0; // fallback minimum for modded/leather pieces
    }

    /**
     * Built-in 3x3 recipe for Leviathan Upgrade:
     * S D S
     * D H D
     * S D S
     * (S = Leviathan Scale, D = Diamond, H = Heart of the Sea)
     */
    public static boolean matchesUpgradeRecipe(int width, int height, List<ItemStack> grid) {
        if (width != 3 || height != 3 || grid.size() < 9) return false;
        return isLeviathanItem(grid.get(0), ID_SCALE)
                && grid.get(1).is(Items.DIAMOND)
                && isLeviathanItem(grid.get(2), ID_SCALE)
                && grid.get(3).is(Items.DIAMOND)
                && grid.get(4).is(Items.HEART_OF_THE_SEA)
                && grid.get(5).is(Items.DIAMOND)
                && isLeviathanItem(grid.get(6), ID_SCALE)
                && grid.get(7).is(Items.DIAMOND)
                && isLeviathanItem(grid.get(8), ID_SCALE);
    }

    private static void tagItem(ItemStack stack, String id) {
        CompoundTag tag = new CompoundTag();
        tag.putString(TAG_LEVIATHAN_ITEM, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }
}
