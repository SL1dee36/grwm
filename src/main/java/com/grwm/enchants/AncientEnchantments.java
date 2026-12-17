package com.grwm.enchants;

import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.List;
import java.util.Optional;

public final class AncientEnchantments {
    public static final Identifier GREEN_BOOK_MODEL = Identifier.fromNamespaceAndPath("grwm", "grimoire");

    public record AncientDef(ResourceKey<Enchantment> key, String name, int maxLevel) {
    }

    // Pickaxes
    public static final ResourceKey<Enchantment> AUTO_SMELT = key("auto_smelt");
    public static final ResourceKey<Enchantment> RESONANCE = key("resonance");
    public static final ResourceKey<Enchantment> DESTROYER = key("destroyer");
    public static final ResourceKey<Enchantment> TORCHBEARER = key("torchbearer");

    // Axes
    public static final ResourceKey<Enchantment> LUMBERJACK = key("lumberjack");
    public static final ResourceKey<Enchantment> SILKWORM = key("silkworm");
    public static final ResourceKey<Enchantment> EXECUTIONER = key("executioner");
    public static final ResourceKey<Enchantment> TOMAHAWK = key("tomahawk");

    // Swords
    public static final ResourceKey<Enchantment> VAMPIRISM = key("vampirism");
    public static final ResourceKey<Enchantment> PARRY = key("parry");
    public static final ResourceKey<Enchantment> REAPER = key("reaper");

    public static final List<AncientDef> ALL = List.of(
            new AncientDef(AUTO_SMELT, "Автоплавка", 1),
            new AncientDef(RESONANCE, "Резонанс", 1),
            new AncientDef(DESTROYER, "Разрушитель", 3),
            new AncientDef(TORCHBEARER, "Факелоносец", 1),
            new AncientDef(LUMBERJACK, "Дровосек", 1),
            new AncientDef(SILKWORM, "Шелкопряд", 1),
            new AncientDef(EXECUTIONER, "Палач", 3),
            new AncientDef(TOMAHAWK, "Томагавк", 3),
            new AncientDef(VAMPIRISM, "Вампиризм", 1),
            new AncientDef(PARRY, "Парирование", 1),
            new AncientDef(REAPER, "Жнец", 1)
    );

    private AncientEnchantments() {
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

    public static int getStoredLevel(ItemStack book, HolderLookup.Provider registries, ResourceKey<Enchantment> key) {
        if (book.isEmpty()) return 0;
        ItemEnchantments enchs = book.get(DataComponents.STORED_ENCHANTMENTS);
        if (enchs == null || enchs.isEmpty()) return 0;
        return lookup(registries, key).map(enchs::getLevel).orElse(0);
    }

    /**
     * Creates a glowing GREEN Ancient Enchanted Book (knowledge_book model) with magenta title.
     */
    public static ItemStack createAncientBook(HolderLookup.Provider registries, ResourceKey<Enchantment> key, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        book.set(DataComponents.ITEM_MODEL, GREEN_BOOK_MODEL);
        book.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        book.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&dДревний гримуар"));
        lookup(registries, key).ifPresent(holder -> {
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            mutable.set(holder, level);
            book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
        });
        TooltipBadges.apply(book, TooltipBadges.Category.GRIMOIRE);
        return book;
    }
}
