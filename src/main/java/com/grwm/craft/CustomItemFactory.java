package com.grwm.craft;

import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Builds native Minecraft 26.4 ItemStacks with full DataComponents (name, lore, enchantments,
 * attributes, unbreakable, glint, CustomModelData, maxStackSize, and CustomData tags).
 */
public final class CustomItemFactory {
    public static final String TAG_CUSTOM_ITEM = "grwm_custom_item";
    public static final String TAG_WORKBENCH = "grwm_workbench";

    private CustomItemFactory() {
    }

    public static ItemStack buildFromRef(CraftModels.ItemRef ref, HolderLookup.Provider registries) {
        if (ref == null || ref.isEmpty()) {
            return ItemStack.EMPTY;
        }
        int count = Math.max(1, Math.min(99, ref.count));
        return switch (ref.type != null ? ref.type : "vanilla") {
            case "custom" -> {
                CraftModels.CustomItemDef def = CraftStorage.getItem(ref.id);
                yield def != null ? buildCustomItem(def, count, registries) : ItemStack.EMPTY;
            }
            case "workbench" -> {
                CraftModels.WorkbenchDef def = CraftStorage.getWorkbench(ref.id);
                yield def != null ? buildWorkbenchItem(def, count) : ItemStack.EMPTY;
            }
            default -> {
                Identifier id = Identifier.tryParse(ref.id);
                if (id == null) yield ItemStack.EMPTY;
                Item item = BuiltInRegistries.ITEM.getValue(id);
                if (item == Items.AIR) yield ItemStack.EMPTY;
                yield new ItemStack(item, count);
            }
        };
    }

    public static ItemStack buildCustomItem(CraftModels.CustomItemDef def, int count, HolderLookup.Provider registries) {
        Identifier matId = Identifier.tryParse(def.material != null ? def.material : "minecraft:diamond");
        Item baseItem = matId != null ? BuiltInRegistries.ITEM.getValue(matId) : Items.DIAMOND;
        if (baseItem == Items.AIR) {
            baseItem = Items.DIAMOND;
        }

        ItemStack stack = new ItemStack(baseItem, Math.max(1, count));

        if (def.name != null && !def.name.isBlank()) {
            stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(def.name));
        }

        if (def.lore != null && !def.lore.isEmpty()) {
            List<Component> loreLines = new ArrayList<>(def.lore.size());
            for (String line : def.lore) {
                loreLines.add(TextFormatter.formatNoItalic(line));
            }
            stack.set(DataComponents.LORE, new ItemLore(loreLines));
        }

        if (def.enchantments != null && !def.enchantments.isEmpty() && registries != null) {
            var enchRegistry = registries.lookup(Registries.ENCHANTMENT);
            if (enchRegistry.isPresent()) {
                ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                for (Map.Entry<String, Integer> entry : def.enchantments.entrySet()) {
                    Identifier enchId = Identifier.tryParse(entry.getKey());
                    if (enchId != null && entry.getValue() != null && entry.getValue() > 0) {
                        ResourceKey<Enchantment> key = ResourceKey.create(Registries.ENCHANTMENT, enchId);
                        enchRegistry.get().get(key).ifPresent(holder -> mutable.set(holder, entry.getValue()));
                    }
                }
                stack.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
            }
        }

        if (def.attributes != null && !def.attributes.isEmpty()) {
            ItemAttributeModifiers.Builder builder = ItemAttributeModifiers.builder();
            int idx = 0;
            for (CraftModels.AttributeDef attrDef : def.attributes) {
                if (attrDef == null || attrDef.attribute == null) continue;
                Identifier attrId = Identifier.tryParse(attrDef.attribute);
                if (attrId == null) continue;
                Optional<Holder.Reference<Attribute>> holder = BuiltInRegistries.ATTRIBUTE.get(attrId);
                if (holder.isEmpty()) continue;

                AttributeModifier.Operation op = parseOperation(attrDef.operation);
                EquipmentSlotGroup slot = parseSlotGroup(attrDef.slot);
                Identifier modId = Identifier.fromNamespaceAndPath("grwm", def.id + "_attr_" + (idx++));
                builder.add(holder.get(), new AttributeModifier(modId, attrDef.amount, op), slot);
            }
            stack.set(DataComponents.ATTRIBUTE_MODIFIERS, builder.build());
        }

        if (def.unbreakable) {
            stack.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        }

        if (def.glint != null) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, def.glint);
        }

        if (def.customModelData != null) {
            stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                    List.of(def.customModelData.floatValue()),
                    List.of(),
                    List.of(),
                    List.of()
            ));
        }

        if (def.maxStackSize != null && def.maxStackSize >= 1 && def.maxStackSize <= 99) {
            stack.set(DataComponents.MAX_STACK_SIZE, def.maxStackSize);
        }

        CompoundTag customTag = new CompoundTag();
        customTag.putString(TAG_CUSTOM_ITEM, def.id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(customTag));
        TooltipBadges.apply(stack, TooltipBadges.Category.CRAFT);

        return stack;
    }

    public static ItemStack buildWorkbenchItem(CraftModels.WorkbenchDef def, int count) {
        Identifier blockId = Identifier.tryParse(def.block != null ? def.block : "minecraft:crafting_table");
        Item baseItem = blockId != null ? BuiltInRegistries.ITEM.getValue(blockId) : Items.CRAFTING_TABLE;
        if (baseItem == Items.AIR) {
            baseItem = Items.CRAFTING_TABLE;
        }

        int w = Math.max(1, Math.min(5, def.width));
        int h = Math.max(1, Math.min(5, def.height));
        ItemStack stack = new ItemStack(baseItem, Math.max(1, count));
        stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("grwm", "custom_workbench_" + w + "x" + h));
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(def.name != null && !def.name.isBlank() ? def.name : "&b" + def.id));

        List<Component> lore = new ArrayList<>();
        if (def.lore != null && !def.lore.isEmpty()) {
            for (String line : def.lore) {
                lore.add(TextFormatter.formatNoItalic(line));
            }
        } else {
            lore.add(TextFormatter.formatNoItalic("&7Верстак &b" + def.width + "x" + def.height));
        }
        stack.set(DataComponents.LORE, new ItemLore(lore));

        if (def.glint) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }

        CompoundTag customTag = new CompoundTag();
        customTag.putString(TAG_WORKBENCH, def.id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(customTag));
        TooltipBadges.apply(stack, TooltipBadges.Category.CRAFT);

        return stack;
    }

    public static String getCustomItemId(ItemStack stack) {
        if (stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        String id = data.copyTag().getStringOr(TAG_CUSTOM_ITEM, "");
        return id.isEmpty() ? null : id;
    }

    public static String getWorkbenchId(ItemStack stack) {
        if (stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        String id = data.copyTag().getStringOr(TAG_WORKBENCH, "");
        return id.isEmpty() ? null : id;
    }

    public static boolean matchesIngredient(ItemStack stack, CraftModels.ItemRef ref) {
        if (ref == null || ref.isEmpty()) {
            return stack.isEmpty();
        }
        if (stack.isEmpty() || stack.getCount() < ref.count) {
            return false;
        }
        String type = ref.type != null ? ref.type : "vanilla";
        return switch (type) {
            case "custom" -> ref.id.equals(getCustomItemId(stack));
            case "workbench" -> ref.id.equals(getWorkbenchId(stack));
            default -> {
                // Plain vanilla ingredient should not accidentally match tagged custom items or workbenches
                if (getCustomItemId(stack) != null || getWorkbenchId(stack) != null) {
                    yield false;
                }
                Identifier itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
                yield itemKey.toString().equals(ref.id);
            }
        };
    }

    private static AttributeModifier.Operation parseOperation(String op) {
        if (op == null) return AttributeModifier.Operation.ADD_VALUE;
        return switch (op.toUpperCase()) {
            case "ADD_MULTIPLIED_BASE" -> AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
            case "ADD_MULTIPLIED_TOTAL" -> AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
            default -> AttributeModifier.Operation.ADD_VALUE;
        };
    }

    private static EquipmentSlotGroup parseSlotGroup(String slot) {
        if (slot == null) return EquipmentSlotGroup.MAINHAND;
        return switch (slot.toUpperCase()) {
            case "OFFHAND" -> EquipmentSlotGroup.OFFHAND;
            case "HAND" -> EquipmentSlotGroup.HAND;
            case "HEAD" -> EquipmentSlotGroup.HEAD;
            case "CHEST" -> EquipmentSlotGroup.CHEST;
            case "LEGS" -> EquipmentSlotGroup.LEGS;
            case "FEET" -> EquipmentSlotGroup.FEET;
            case "ARMOR" -> EquipmentSlotGroup.ARMOR;
            case "ANY" -> EquipmentSlotGroup.ANY;
            default -> EquipmentSlotGroup.MAINHAND;
        };
    }
}
