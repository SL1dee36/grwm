package com.grwm.fletching;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetEnchantmentsFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;
import net.minecraft.world.level.storage.loot.providers.number.ints.ConstantValue;
import net.minecraft.world.level.storage.loot.providers.number.ints.UniformGenerator;

import java.util.Set;

/**
 * - Right Click on a Fletching Table opens the Bow Upgrading GUI.
 * - Injects the 5 custom bow enchantment books into world chest loot tables.
 */
public final class FletchingTableManager {
    private static final Set<ResourceKey<LootTable>> TARGET_LOOT_TABLES = Set.of(
            BuiltInLootTables.SIMPLE_DUNGEON,
            BuiltInLootTables.ABANDONED_MINESHAFT,
            BuiltInLootTables.STRONGHOLD_LIBRARY,
            BuiltInLootTables.STRONGHOLD_CORRIDOR,
            BuiltInLootTables.PILLAGER_OUTPOST,
            BuiltInLootTables.WOODLAND_MANSION,
            BuiltInLootTables.ANCIENT_CITY,
            BuiltInLootTables.BASTION_TREASURE,
            BuiltInLootTables.VILLAGE_FLETCHER,
            BuiltInLootTables.END_CITY_TREASURE
    );

    private FletchingTableManager() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.PASS;
            }
            if (serverPlayer.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            GrwmConfig.FletchingConfig cfg = GrwmMod.getConfig().fletching;
            if (!cfg.enabled) {
                return InteractionResult.PASS;
            }
            if (!world.getBlockState(hitResult.getBlockPos()).is(Blocks.FLETCHING_TABLE)) {
                return InteractionResult.PASS;
            }

            serverPlayer.openMenu(new SimpleMenuProvider(
                    (syncId, inv, p) -> new FletchingTableMenu(syncId, inv),
                    TextFormatter.format(cfg.guiTitle)
            ));
            return InteractionResult.SUCCESS;
        });

        LootTableEvents.MODIFY.register((key, tableBuilder, source, registries) -> {
            GrwmConfig.FletchingConfig cfg = GrwmMod.getConfig().fletching;
            if (!cfg.enabled || !cfg.generateBooksInLoot || !TARGET_LOOT_TABLES.contains(key)) {
                return;
            }

            var enchRegOpt = registries.lookup(Registries.ENCHANTMENT);
            if (enchRegOpt.isEmpty()) {
                return;
            }
            var enchReg = enchRegOpt.get();

            LootPool.Builder pool = LootPool.lootPool()
                    .setRolls(Holder.direct(new ConstantValue(1)))
                    .when(LootItemRandomChanceCondition.randomChance(cfg.lootBookChance));

            boolean addedAny = false;
            for (BowEnchantments.BowEnchantDef def : BowEnchantments.ALL) {
                var holderOpt = enchReg.get(def.key());
                if (holderOpt.isPresent()) {
                    var levelRange = new UniformGenerator(
                            Holder.direct(new ConstantValue(1)),
                            Holder.direct(new ConstantValue(def.maxLevel()))
                    );
                    var enchFunc = new SetEnchantmentsFunction.Builder()
                            .withEnchantment(holderOpt.get(), Holder.direct(levelRange));
                    pool.add(LootItem.lootTableItem(Items.BOOK).apply(enchFunc));
                    addedAny = true;
                }
            }

            if (addedAny) {
                tableBuilder.withPool(pool);
            }
        });
    }
}
