package com.grwm.craft;

import com.grwm.util.TextFormatter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Native 6x9 GUI that displays either the visual crafting/station recipe (up to 5x5)
 * or detailed acquisition instructions ("How to obtain") for any GRWM catalog item.
 */
public class CustomRecipeViewMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;
    private static final int BACK_SLOT = 45;
    private static final int STATION_SLOT = 16;
    private static final int RESULT_SLOT = 34;

    private final SimpleContainer container;
    private final boolean canGive;

    public record RecipeDisplay(
            ItemStack result,
            String stationTitle,
            ItemStack stationIcon,
            int gridWidth,
            int gridHeight,
            List<ItemStack> gridItems,
            List<String> obtainLines
    ) {}

    public static void open(ServerPlayer player, RecipeDisplay display, boolean canGive) {
        String title = display.gridItems != null && !display.gridItems.isEmpty()
                ? "&8Крафт предмета"
                : "&8Как получить предмет";
        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new CustomRecipeViewMenu(syncId, inv, display, canGive),
                TextFormatter.format(title)
        ));
    }

    private CustomRecipeViewMenu(int syncId, Inventory playerInv, RecipeDisplay display, boolean canGive) {
        this(syncId, playerInv, display, canGive, new SimpleContainer(GUI_SIZE));
    }

    private CustomRecipeViewMenu(int syncId, Inventory playerInv, RecipeDisplay display, boolean canGive, SimpleContainer container) {
        super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
        this.container = container;
        this.canGive = canGive;
        render(display);
    }

    private void render(RecipeDisplay display) {
        ItemStack filler = new ItemStack(Items.STAINED_GLASS_PANE.gray());
        filler.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(" "));
        for (int i = 0; i < GUI_SIZE; i++) {
            container.setItem(i, filler.copy());
        }

        boolean hasGrid = display.gridItems != null && !display.gridItems.isEmpty();

        if (hasGrid) {
            int w = Math.max(1, Math.min(5, display.gridWidth));
            int h = Math.max(1, Math.min(5, display.gridHeight));
            // Center smaller grids nicely inside the 5x5 left area (cols 1..5, rows 0..4)
            int colOff = 1 + (5 - w) / 2;
            int rowOff = (5 - h) / 2;
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    int idx = r * w + c;
                    ItemStack ing = idx < display.gridItems.size() ? display.gridItems.get(idx) : ItemStack.EMPTY;
                    container.setItem((rowOff + r) * 9 + (colOff + c), ing.isEmpty() ? ItemStack.EMPTY : ing.copy());
                }
            }

            // Station info icon
            ItemStack station = display.stationIcon != null && !display.stationIcon.isEmpty()
                    ? display.stationIcon.copy()
                    : new ItemStack(Items.CRAFTING_TABLE);
            station.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&e" + display.stationTitle));
            if (display.obtainLines != null && !display.obtainLines.isEmpty()) {
                List<Component> lore = new ArrayList<>();
                for (String line : display.obtainLines) {
                    lore.add(TextFormatter.formatNoItalic(line));
                }
                station.set(DataComponents.LORE, new ItemLore(lore));
            }
            container.setItem(STATION_SLOT, station);

            // Result item
            container.setItem(RESULT_SLOT, display.result.copy());
        } else {
            // No crafting grid -> show item + "How to obtain" info book in center
            container.setItem(21, display.result.copy());

            ItemStack infoBook = new ItemStack(Items.WRITABLE_BOOK);
            infoBook.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bКак получить"));
            List<Component> lore = new ArrayList<>();
            if (display.obtainLines != null && !display.obtainLines.isEmpty()) {
                for (String line : display.obtainLines) {
                    lore.add(TextFormatter.formatNoItalic(line));
                }
            } else {
                lore.add(TextFormatter.formatNoItalic("&7Рецепт крафта не задан."));
                lore.add(TextFormatter.formatNoItalic("&7Создайте рецепт в редакторе &f/cc&7."));
            }
            infoBook.set(DataComponents.LORE, new ItemLore(lore));
            container.setItem(23, infoBook);
        }

        // Back button
        ItemStack back = new ItemStack(Items.ARROW);
        back.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&e← Назад в каталог"));
        container.setItem(BACK_SLOT, back);
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return false;
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (!(player instanceof ServerPlayer sp)) return;
        if (slotId == BACK_SLOT && (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE)) {
            sp.level().playSound(null, sp.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5f, 1.0f);
            CustomCatalogMenu.open(sp, canGive);
            return;
        }
        broadcastFullState();
    }
}
