package com.grwm.gear;

import com.grwm.boss.LeviathanItems;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DamageResistant;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Anvil inlay upgrade system for ANY tool, weapon, or armor piece (vanilla & custom).
 * Supports up to 2 distinct inlays per item using Diamond, Obsidian, Emerald, Quartz, Redstone, or Amethyst.
 */
public final class GearInlayManager {
    public static final String TAG_INLAYS = "grwm_inlays";
    public static final int MAX_INLAYS = 2;
    public static final int ANVIL_XP_COST = 8;

    public enum InlayType {
        DIAMOND("diamond", Items.DIAMOND, "&bИнкрустация: Алмаз", "+250 прочности, +1 урон/броня"),
        OBSIDIAN("obsidian", Items.OBSIDIAN, "&5Инкрустация: Обсидиан", "+400 прочности, защита от огня"),
        EMERALD("emerald", Items.EMERALD, "&aИнкрустация: Изумруд", "+25% опыта с руд и мобов"),
        QUARTZ("quartz", Items.QUARTZ, "&fИнкрустация: Кварц", "+1.5 урона / +1 твёрдости брони"),
        REDSTONE("redstone", Items.REDSTONE, "&cИнкрустация: Редстоун", "+15% скор. атаки / +4% скор. бега"),
        AMETHYST("amethyst", Items.AMETHYST_SHARD, "&dИнкрустация: Аметист", "магнит дропа (5 бл.)");

        public final String id;
        public final Item material;
        public final String title;
        public final String summary;

        InlayType(String id, Item material, String title, String summary) {
            this.id = id;
            this.material = material;
            this.title = title;
            this.summary = summary;
        }

        public static InlayType fromStack(ItemStack stack) {
            if (stack.isEmpty()) return null;
            for (InlayType t : values()) {
                if (stack.is(t.material)) return t;
            }
            return null;
        }
    }

    private GearInlayManager() {
    }

    public static void register() {
        // Emerald (+25% XP) & Amethyst (drop magnet) on block break
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (!(world instanceof ServerLevel level) || !(player instanceof ServerPlayer sp)) return;
            ItemStack tool = sp.getMainHandItem();
            if (hasInlay(tool, InlayType.EMERALD)) {
                String blockId = state.getBlock().toString();
                if (blockId.contains("ore") || blockId.contains("spawner") || blockId.contains("sculk")) {
                    ExperienceOrb.award(level, Vec3.atCenterOf(pos), 2);
                }
            }
            if (hasInlay(tool, InlayType.AMETHYST)) {
                pullDrops(level, Vec3.atCenterOf(pos), sp);
            }
        });

        // Emerald (+25% XP) & Amethyst (drop magnet) on mob kill
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            if (!(damageSource.getEntity() instanceof ServerPlayer sp)) return;
            ItemStack weapon = sp.getMainHandItem();
            if (hasInlay(weapon, InlayType.EMERALD)) {
                ExperienceOrb.award(level, entity.position(), 3);
            }
            if (hasInlay(weapon, InlayType.AMETHYST)) {
                pullDrops(level, entity.position(), sp);
            }
        });
    }

    private static void pullDrops(ServerLevel level, Vec3 origin, ServerPlayer player) {
        AABB box = new AABB(origin.x - 5.0, origin.y - 5.0, origin.z - 5.0,
                origin.x + 5.0, origin.y + 5.0, origin.z + 5.0);
        Vec3 target = player.position().add(0, 0.8, 0);
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box)) {
            Vec3 dir = target.subtract(item.position()).normalize().scale(0.45);
            item.setDeltaMovement(dir);
            item.needsSync = true;
        }
    }

    public static boolean isUpgradeableGear(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem()) return false;
        return LeviathanItems.isArmorPiece(stack)
                || stack.has(DataComponents.TOOL)
                || stack.has(DataComponents.WEAPON)
                || stack.getItem().toString().contains("sword")
                || stack.getItem().toString().contains("pickaxe")
                || stack.getItem().toString().contains("axe")
                || stack.getItem().toString().contains("shovel")
                || stack.getItem().toString().contains("hoe")
                || stack.getItem().toString().contains("bow");
    }

    public static Set<String> getInlays(ItemStack stack) {
        Set<String> set = new LinkedHashSet<>();
        if (stack.isEmpty()) return set;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return set;
        String raw = data.copyTag().getStringOr(TAG_INLAYS, "");
        if (!raw.isBlank()) {
            set.addAll(Arrays.asList(raw.split(",")));
        }
        return set;
    }

    public static boolean hasInlay(ItemStack stack, InlayType type) {
        return getInlays(stack).contains(type.id);
    }

    public static boolean canApplyInlay(ItemStack gear, ItemStack material) {
        if (!isUpgradeableGear(gear)) return false;
        InlayType inlay = InlayType.fromStack(material);
        if (inlay == null) return false;
        Set<String> existing = getInlays(gear);
        return existing.size() < MAX_INLAYS && !existing.contains(inlay.id);
    }

    public static ItemStack applyInlay(ItemStack gear, InlayType inlay) {
        ItemStack out = gear.copy();
        Set<String> inlays = getInlays(out);
        inlays.add(inlay.id);

        CustomData existingData = out.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = existingData != null ? existingData.copyTag() : new CompoundTag();
        tag.putString(TAG_INLAYS, String.join(",", inlays));
        out.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        boolean isArmor = LeviathanItems.isArmorPiece(out);
        EquipmentSlotGroup group = EquipmentSlotGroup.MAINHAND;
        if (isArmor) {
            var eq = out.get(DataComponents.EQUIPPABLE);
            if (eq != null) group = EquipmentSlotGroup.bySlot(eq.slot());
        }

        // Apply durability / fireproof / attribute bonuses
        int currentMaxDmg = out.getOrDefault(DataComponents.MAX_DAMAGE, out.getMaxDamage());
        if (inlay == InlayType.DIAMOND) {
            out.set(DataComponents.MAX_DAMAGE, currentMaxDmg + 250);
            if (isArmor) {
                addModifier(out, Attributes.ARMOR, "inlay_diamond_armor", 1.0, AttributeModifier.Operation.ADD_VALUE, group);
            } else {
                addModifier(out, Attributes.ATTACK_DAMAGE, "inlay_diamond_dmg", 1.0, AttributeModifier.Operation.ADD_VALUE, group);
            }
        } else if (inlay == InlayType.OBSIDIAN) {
            out.set(DataComponents.MAX_DAMAGE, currentMaxDmg + 400);
            DamageResistant fireResist = Items.NETHERITE_INGOT.components().get(DataComponents.DAMAGE_RESISTANT);
            if (fireResist != null) {
                out.set(DataComponents.DAMAGE_RESISTANT, fireResist);
            }
        } else if (inlay == InlayType.QUARTZ) {
            if (isArmor) {
                addModifier(out, Attributes.ARMOR_TOUGHNESS, "inlay_quartz_tough", 1.0, AttributeModifier.Operation.ADD_VALUE, group);
            } else {
                addModifier(out, Attributes.ATTACK_DAMAGE, "inlay_quartz_dmg", 1.5, AttributeModifier.Operation.ADD_VALUE, group);
            }
        } else if (inlay == InlayType.REDSTONE) {
            if (isArmor) {
                addModifier(out, Attributes.MOVEMENT_SPEED, "inlay_redstone_move", 0.04, AttributeModifier.Operation.ADD_MULTIPLIED_BASE, group);
            } else {
                addModifier(out, Attributes.ATTACK_SPEED, "inlay_redstone_spd", 0.15, AttributeModifier.Operation.ADD_MULTIPLIED_BASE, group);
            }
        }

        // Append clean lore line (no bold, no gradient)
        ItemLore oldLore = out.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        List<Component> lines = new ArrayList<>(oldLore.lines());
        lines.add(TextFormatter.formatNoItalic(inlay.title + " &7(" + inlay.summary + ")"));
        out.set(DataComponents.LORE, new ItemLore(lines));

        return out;
    }

    private static void addModifier(
            ItemStack stack,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr,
            String id,
            double amount,
            AttributeModifier.Operation op,
            EquipmentSlotGroup group
    ) {
        ItemAttributeModifiers existing = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        ItemAttributeModifiers.Builder builder = ItemAttributeModifiers.builder();
        for (var entry : existing.modifiers()) {
            builder.add(entry.attribute(), entry.modifier(), entry.slot());
        }
        builder.add(attr, new AttributeModifier(Identifier.fromNamespaceAndPath("grwm", id), amount, op), group);
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS, builder.build());
    }
}
