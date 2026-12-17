package com.grwm.enchants;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetComponentsFunction;
import net.minecraft.world.level.storage.loot.functions.SetEnchantmentsFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;
import net.minecraft.world.level.storage.loot.providers.number.ints.ConstantValue;

import java.util.List;
import java.util.Set;

/**
 * Injects all 11 Ancient Books (green knowledge_book model + magenta title) into their
 * specific dungeon loot tables and handles ultra-rare boss drops for Destroyer & Executioner.
 */
public final class AncientLootManager {
    private static final Set<ResourceKey<LootTable>> AUTO_SMELT_LOOT = Set.of(
            BuiltInLootTables.NETHER_BRIDGE, BuiltInLootTables.BASTION_TREASURE,
            BuiltInLootTables.BASTION_OTHER, BuiltInLootTables.BASTION_BRIDGE
    );
    private static final Set<ResourceKey<LootTable>> RESONANCE_LOOT = Set.of(
            BuiltInLootTables.SIMPLE_DUNGEON, BuiltInLootTables.ABANDONED_MINESHAFT,
            BuiltInLootTables.STRONGHOLD_CORRIDOR, BuiltInLootTables.ANCIENT_CITY
    );
    private static final Set<ResourceKey<LootTable>> TORCHBEARER_LOOT = Set.of(
            BuiltInLootTables.ABANDONED_MINESHAFT, BuiltInLootTables.SIMPLE_DUNGEON,
            BuiltInLootTables.STRONGHOLD_CORRIDOR
    );
    private static final Set<ResourceKey<LootTable>> LUMBERJACK_LOOT = Set.of(
            BuiltInLootTables.WOODLAND_MANSION, BuiltInLootTables.PILLAGER_OUTPOST,
            BuiltInLootTables.VILLAGE_TAIGA_HOUSE
    );
    private static final Set<ResourceKey<LootTable>> SILKWORM_LOOT = Set.of(
            BuiltInLootTables.VILLAGE_FLETCHER, BuiltInLootTables.VILLAGE_CARTOGRAPHER,
            BuiltInLootTables.VILLAGE_PLAINS_HOUSE, BuiltInLootTables.ABANDONED_MINESHAFT
    );
    private static final Set<ResourceKey<LootTable>> TOMAHAWK_LOOT = Set.of(
            BuiltInLootTables.UNDERWATER_RUIN_BIG, BuiltInLootTables.UNDERWATER_RUIN_SMALL,
            BuiltInLootTables.SHIPWRECK_TREASURE, BuiltInLootTables.BURIED_TREASURE
    );
    private static final Set<ResourceKey<LootTable>> VAMPIRISM_LOOT = Set.of(
            BuiltInLootTables.DESERT_PYRAMID, BuiltInLootTables.JUNGLE_TEMPLE,
            BuiltInLootTables.SIMPLE_DUNGEON
    );
    private static final Set<ResourceKey<LootTable>> PARRY_LOOT = Set.of(
            BuiltInLootTables.NETHER_BRIDGE, BuiltInLootTables.PILLAGER_OUTPOST,
            BuiltInLootTables.TRIAL_CHAMBERS_REWARD, BuiltInLootTables.TRIAL_CHAMBERS_REWARD_OMINOUS
    );
    private static final Set<ResourceKey<LootTable>> REAPER_LOOT = Set.of(
            BuiltInLootTables.WOODLAND_MANSION, BuiltInLootTables.ABANDONED_MINESHAFT,
            BuiltInLootTables.UNDERWATER_RUIN_BIG
    );

    private static final Set<ResourceKey<LootTable>> ALL_WORLD_CHESTS = Set.of(
            BuiltInLootTables.SIMPLE_DUNGEON, BuiltInLootTables.ABANDONED_MINESHAFT,
            BuiltInLootTables.DESERT_PYRAMID, BuiltInLootTables.JUNGLE_TEMPLE,
            BuiltInLootTables.WOODLAND_MANSION, BuiltInLootTables.PILLAGER_OUTPOST,
            BuiltInLootTables.STRONGHOLD_LIBRARY, BuiltInLootTables.NETHER_BRIDGE,
            BuiltInLootTables.BASTION_TREASURE, BuiltInLootTables.ANCIENT_CITY,
            BuiltInLootTables.END_CITY_TREASURE, BuiltInLootTables.SHIPWRECK_TREASURE
    );

    private AncientLootManager() {
    }

    public static void register() {
        LootTableEvents.MODIFY.register((key, tableBuilder, source, registries) -> {
            GrwmConfig.AncientEnchantsConfig cfg = GrwmMod.getConfig().ancientEnchants;
            if (!cfg.enabled || !cfg.generateBooksInLoot) return;

            var enchRegOpt = registries.lookup(Registries.ENCHANTMENT);
            if (enchRegOpt.isEmpty()) return;
            var enchReg = enchRegOpt.get();

            float normal = cfg.normalDungeonBookChance;
            if (AUTO_SMELT_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.AUTO_SMELT, normal);
            if (RESONANCE_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.RESONANCE, normal);
            if (TORCHBEARER_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.TORCHBEARER, normal);
            if (LUMBERJACK_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.LUMBERJACK, normal);
            if (SILKWORM_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.SILKWORM, normal);
            if (TOMAHAWK_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.TOMAHAWK, normal);
            if (VAMPIRISM_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.VAMPIRISM, normal);
            if (PARRY_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.PARRY, normal);
            if (REAPER_LOOT.contains(key)) addAncientPool(tableBuilder, enchReg, AncientEnchantments.REAPER, normal);

            // Ultra-rare Destroyer (higher in End Cities)
            if (key.equals(BuiltInLootTables.END_CITY_TREASURE)) {
                addAncientPool(tableBuilder, enchReg, AncientEnchantments.DESTROYER, cfg.endBastionBonusChance);
            } else if (ALL_WORLD_CHESTS.contains(key)) {
                addAncientPool(tableBuilder, enchReg, AncientEnchantments.DESTROYER, cfg.ultraRareBookChance);
            }

            // Ultra-rare Executioner (higher in Bastions & Ancient Cities)
            if (key.equals(BuiltInLootTables.BASTION_TREASURE) || key.equals(BuiltInLootTables.ANCIENT_CITY)) {
                addAncientPool(tableBuilder, enchReg, AncientEnchantments.EXECUTIONER, cfg.endBastionBonusChance);
            } else if (ALL_WORLD_CHESTS.contains(key)) {
                addAncientPool(tableBuilder, enchReg, AncientEnchantments.EXECUTIONER, cfg.ultraRareBookChance);
            }
        });

        // Boss drops for ultra-rare Destroyer & Executioner books
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            GrwmConfig.AncientEnchantsConfig cfg = GrwmMod.getConfig().ancientEnchants;
            if (!cfg.enabled || !(entity.level() instanceof ServerLevel level)) return;

            boolean isBoss = entity instanceof WitherBoss
                    || entity instanceof EnderDragon
                    || entity instanceof Warden
                    || entity instanceof ElderGuardian;
            if (!isBoss) return;

            if (level.getRandom().nextFloat() <= cfg.bossDropChance) {
                ResourceKey<Enchantment> chosen = level.getRandom().nextBoolean()
                        ? AncientEnchantments.DESTROYER
                        : AncientEnchantments.EXECUTIONER;
                ItemStack book = AncientEnchantments.createAncientBook(level.registryAccess(), chosen, 1);
                level.addFreshEntity(new ItemEntity(level, entity.getX(), entity.getY() + 0.5, entity.getZ(), book));
            }
        });
    }

    private static void addAncientPool(
            LootTable.Builder tableBuilder,
            net.minecraft.core.HolderLookup.RegistryLookup<Enchantment> enchReg,
            ResourceKey<Enchantment> enchKey,
            float chance
    ) {
        var holderOpt = enchReg.get(enchKey);
        if (holderOpt.isEmpty()) return;

        var enchFunc = new SetEnchantmentsFunction.Builder()
                .withEnchantment(holderOpt.get(), Holder.direct(new ConstantValue(1)));

        LootPool.Builder pool = LootPool.lootPool()
                .setRolls(Holder.direct(new ConstantValue(1)))
                .when(LootItemRandomChanceCondition.randomChance(chance))
                .add(LootItem.lootTableItem(Items.ENCHANTED_BOOK)
                        .apply(enchFunc)
                        .apply(SetComponentsFunction.setComponent(DataComponents.ITEM_MODEL, AncientEnchantments.GREEN_BOOK_MODEL))
                        .apply(SetComponentsFunction.setComponent(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true))
                        .apply(SetComponentsFunction.setComponent(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&dДревний гримуар")))
                        .apply(SetComponentsFunction.setComponent(DataComponents.LORE, TooltipBadges.withBadge(TooltipBadges.Category.GRIMOIRE, List.of())))
                        .apply(SetComponentsFunction.setComponent(DataComponents.TOOLTIP_STYLE, TooltipBadges.GRWM_TOOLTIP_STYLE)));

        tableBuilder.withPool(pool);
    }
}
