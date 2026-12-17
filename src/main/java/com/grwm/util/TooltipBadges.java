package com.grwm.util;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies Dredge-style pixel icon badges and custom GRWM tooltip frame to custom GRWM items.
 */
public final class TooltipBadges {
    public static final Identifier GRWM_TOOLTIP_STYLE = Identifier.fromNamespaceAndPath("grwm", "grwm");
    private static final FontDescription ICON_FONT = new FontDescription.Resource(Identifier.fromNamespaceAndPath("grwm", "icon"));
    private static final FontDescription TOOLTIP_FONT = new FontDescription.Resource(Identifier.fromNamespaceAndPath("grwm", "tooltip"));

    public enum Category {
        WEAPON("0 ", "GRWM", 0xFFFFFF),
        DIMENSION("1 ", "GRWM", 0xFFFFFF),
        LEVIATHAN("2 ", "GRWM", 0xFFFFFF),
        CRAFT("3 ", "GRWM", 0xFFFFFF),
        GRIMOIRE("4 ", "GRWM", 0xFFFFFF);

        final String iconGlyph;
        final String label;
        final int color;

        Category(String iconGlyph, String label, int color) {
            this.iconGlyph = iconGlyph;
            this.label = label;
            this.color = color;
        }
    }

    private TooltipBadges() {
    }

    public static Component badgeLine(Category category) {
        return Component.empty()
                .append(Component.literal(category.iconGlyph)
                        .setStyle(Style.EMPTY.withColor(0xFFFFFF).withFont(ICON_FONT).withItalic(false)))
                .append(Component.literal(category.label)
                        .setStyle(Style.EMPTY.withColor(category.color).withFont(TOOLTIP_FONT).withItalic(false)));
    }

    public static ItemLore withBadge(Category category, List<Component> existingLines) {
        List<Component> lines = new ArrayList<>(existingLines.size() + 1);
        lines.add(badgeLine(category));
        lines.addAll(existingLines);
        return new ItemLore(lines);
    }

    public static void apply(ItemStack stack, Category category) {
        ItemLore oldLore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        stack.set(DataComponents.LORE, withBadge(category, oldLore.lines()));
        stack.set(DataComponents.TOOLTIP_STYLE, GRWM_TOOLTIP_STYLE);
    }
}
