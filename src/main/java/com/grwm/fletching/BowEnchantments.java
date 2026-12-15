package com.grwm.fletching;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.List;
import java.util.Optional;

public final class BowEnchantments {
    public record BowEnchantDef(
            ResourceKey<Enchantment> key,
            String displayName,
            String description,
            int maxLevel,
            ResourceKey<Enchantment> incompatibleWith,
            String incompatibleName
    ) {
    }

    public static final ResourceKey<Enchantment> TRIPLE_SHOT = key("triple_shot");
    public static final ResourceKey<Enchantment> LIGHTNING = key("lightning");
    public static final ResourceKey<Enchantment> FROST_ASPECT = key("frost_aspect");

    public static final List<BowEnchantDef> ALL = List.of(
            new BowEnchantDef(
                    TRIPLE_SHOT,
                    "Тройной выстрел",
                    "Выпускает 3 стрелы вертикальным веером",
                    1,
                    LIGHTNING,
                    "Молниеносность"
            ),
            new BowEnchantDef(
                    LIGHTNING,
                    "Молниеносность",
                    "Призывает молнию при попадании стрелы",
                    2,
                    TRIPLE_SHOT,
                    "Тройной выстрел"
            ),
            new BowEnchantDef(
                    FROST_ASPECT,
                    "Заморозка",
                    "Замораживает и замедляет цель при попадании",
                    2,
                    Enchantments.FLAME,
                    "Воспламенение"
            )
    );

    private BowEnchantments() {
    }

    private static ResourceKey<Enchantment> key(String path) {
        return ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("grwm", path));
    }

    public static Optional<Holder.Reference<Enchantment>> lookup(HolderLookup.Provider registries, ResourceKey<Enchantment> key) {
        return registries.lookup(Registries.ENCHANTMENT).flatMap(reg -> reg.get(key));
    }

    public static int getLevel(ItemStack stack, HolderLookup.Provider registries, ResourceKey<Enchantment> key) {
        if (stack.isEmpty()) return 0;
        ItemEnchantments enchs = stack.get(DataComponents.ENCHANTMENTS);
        if (enchs == null || enchs.isEmpty()) return 0;
        return lookup(registries, key).map(enchs::getLevel).orElse(0);
    }

    public static ItemStack createEnchantedBook(HolderLookup.Provider registries, ResourceKey<Enchantment> key, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        lookup(registries, key).ifPresent(holder -> {
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            mutable.set(holder, level);
            book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
        });
        return book;
    }
}
