package com.grwm.dimensions;

import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/**
 * Custom items and 3x3 crafting recipes for the Cavern Portal Frame and Cavern Tablet.
 */
public final class DimensionItems {
    public static final String TAG_DIM_ITEM = "grwm_dim_item";
    public static final String ID_CAVERN_FRAME = "cavern_portal_frame";
    public static final String ID_CAVERN_TABLET = "cavern_tablet";

    public static final Identifier MODEL_FRAME = Identifier.fromNamespaceAndPath("grwm", "cavern_portal_frame");
    public static final Identifier MODEL_FRAME_FILLED = Identifier.fromNamespaceAndPath("grwm", "cavern_portal_frame_filled");
    public static final Identifier MODEL_TABLET = Identifier.fromNamespaceAndPath("grwm", "cavern_tablet");
    public static final Identifier MODEL_CAVERN_PORTAL = Identifier.fromNamespaceAndPath("grwm", "cavern_portal");
    public static final Identifier MODEL_SKY_PORTAL = Identifier.fromNamespaceAndPath("grwm", "sky_portal");

    private DimensionItems() {
    }

    public static ItemStack createCavernFrame(int count) {
        ItemStack stack = new ItemStack(Items.DEEPSLATE_BRICKS, Math.max(1, count));
        stack.set(DataComponents.ITEM_MODEL, MODEL_FRAME);
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bРамка портала подземелий"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Постройте кольцо 3x3 (12 рамок), как портал в Энд."),
                TextFormatter.formatNoItalic("&7Вставьте 12 Скрижалей подземелий для активации.")
        )));
        tagItem(stack, ID_CAVERN_FRAME);
        TooltipBadges.apply(stack, TooltipBadges.Category.DIMENSION);
        return stack;
    }

    public static ItemStack createCavernTablet(int count) {
        ItemStack stack = new ItemStack(Items.ECHO_SHARD, Math.max(1, count));
        stack.set(DataComponents.ITEM_MODEL, MODEL_TABLET);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&eСкрижаль подземелий"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Выкована из всех драгоценных руд."),
                TextFormatter.formatNoItalic("&7ПКМ по Рамке портала подземелий для вставки.")
        )));
        tagItem(stack, ID_CAVERN_TABLET);
        TooltipBadges.apply(stack, TooltipBadges.Category.DIMENSION);
        return stack;
    }

    public static ItemStack createDisplayStack(Identifier modelId) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.ITEM_MODEL, modelId);
        return stack;
    }

    public static boolean isCavernFrame(ItemStack stack) {
        return hasId(stack, ID_CAVERN_FRAME);
    }

    public static boolean isCavernTablet(ItemStack stack) {
        return hasId(stack, ID_CAVERN_TABLET);
    }

    private static boolean hasId(ItemStack stack, String id) {
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && id.equals(data.copyTag().getStringOr(TAG_DIM_ITEM, ""));
    }

    private static void tagItem(ItemStack stack, String id) {
        CompoundTag tag = new CompoundTag();
        tag.putString(TAG_DIM_ITEM, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /**
     * 3x3 recipe for 2x Cavern Portal Frame:
     * O D O
     * A M A
     * O D O
     * O = Obsidian, D = Cobbled Deepslate / Deepslate Bricks, A = Amethyst Shard, M = Diamond
     */
    public static boolean matchesCavernFrameRecipe(int width, int height, List<ItemStack> grid) {
        if (width != 3 || height != 3 || grid.size() < 9) return false;
        return grid.get(0).is(Items.OBSIDIAN)
                && isDeepslate(grid.get(1))
                && grid.get(2).is(Items.OBSIDIAN)
                && grid.get(3).is(Items.AMETHYST_SHARD)
                && grid.get(4).is(Items.DIAMOND)
                && grid.get(5).is(Items.AMETHYST_SHARD)
                && grid.get(6).is(Items.OBSIDIAN)
                && isDeepslate(grid.get(7))
                && grid.get(8).is(Items.OBSIDIAN);
    }

    /**
     * 3x3 recipe for 2x Cavern Tablet (all precious ores/gems + Eye of Ender in center):
     * D E G
     * L O R
     * A Q C
     * D=Diamond, E=Emerald, G=Gold Ingot, L=Lapis Lazuli, O=Eye of Ender,
     * R=Redstone, A=Amethyst Shard, Q=Quartz, C=Copper Ingot
     */
    public static boolean matchesCavernTabletRecipe(int width, int height, List<ItemStack> grid) {
        if (width != 3 || height != 3 || grid.size() < 9) return false;
        return grid.get(0).is(Items.DIAMOND)
                && grid.get(1).is(Items.EMERALD)
                && grid.get(2).is(Items.GOLD_INGOT)
                && grid.get(3).is(Items.LAPIS_LAZULI)
                && grid.get(4).is(Items.ENDER_EYE)
                && grid.get(5).is(Items.REDSTONE)
                && grid.get(6).is(Items.AMETHYST_SHARD)
                && grid.get(7).is(Items.QUARTZ)
                && grid.get(8).is(Items.COPPER_INGOT);
    }

    private static boolean isDeepslate(ItemStack stack) {
        return stack.is(Items.COBBLED_DEEPSLATE) || stack.is(Items.DEEPSLATE) || stack.is(Items.DEEPSLATE_BRICKS);
    }
}
