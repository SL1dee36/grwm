package com.grwm.craft;

import com.grwm.util.TextFormatter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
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
 * Native 6x9 chest GUI supporting custom crafting grids from 2x2 up to 5x5.
 * Left side (cols 0..width-1, rows 0..height-1) = real interactive crafting grid.
 * Slot 25 (row 2, col 7) = result output slot.
 * All other top slots are locked filler panes that cannot be taken or duped.
 */
public class CustomWorkbenchMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;
    private static final int INFO_SLOT = 7;
    private static final int RESULT_SLOT = 25;

    private final CraftModels.WorkbenchDef bench;
    private final SimpleContainer container;
    private CraftModels.CustomRecipeDef currentMatch = null;

    public CustomWorkbenchMenu(int syncId, Inventory playerInv, CraftModels.WorkbenchDef bench) {
        this(syncId, playerInv, bench, new SimpleContainer(GUI_SIZE));
    }

    private CustomWorkbenchMenu(int syncId, Inventory playerInv, CraftModels.WorkbenchDef bench, SimpleContainer container) {
        super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
        this.bench = bench;
        this.container = container;
        setupDecoration();
    }

    private boolean isGridSlot(int slot) {
        if (slot < 0 || slot >= GUI_SIZE) return false;
        int row = slot / 9;
        int col = slot % 9;
        return row < bench.height && col < bench.width;
    }

    private void setupDecoration() {
        ItemStack filler = new ItemStack(Items.STAINED_GLASS_PANE.gray());
        filler.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(" "));

        for (int i = 0; i < GUI_SIZE; i++) {
            if (!isGridSlot(i) && i != RESULT_SLOT) {
                container.setItem(i, filler.copy());
            }
        }

        ItemStack info = new ItemStack(Items.CRAFTING_TABLE);
        info.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(bench.name));
        info.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Сетка крафта: &b" + bench.width + "x" + bench.height),
                TextFormatter.formatNoItalic("&7Выложите ингредиенты слева")
        )));
        container.setItem(INFO_SLOT, info);
        container.setItem(RESULT_SLOT, ItemStack.EMPTY);
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        if (slot.index < GUI_SIZE && !isGridSlot(slot.index)) {
            return false;
        }
        return super.canTakeItemForPickAll(stack, slot);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index == RESULT_SLOT) {
            return ItemStack.EMPTY;
        }
        if (index < GUI_SIZE) {
            if (!isGridSlot(index)) {
                return ItemStack.EMPTY;
            }
            Slot slot = this.slots.get(index);
            if (!slot.hasItem()) return ItemStack.EMPTY;
            ItemStack stack = slot.getItem();
            ItemStack copy = stack.copy();
            if (!this.moveItemStackTo(stack, GUI_SIZE, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
            slot.setChanged();
            updateResult(player);
            return copy;
        }

        // Shift-click from player inventory -> move ONLY into crafting grid slots
        Slot slot = this.slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();

        for (int row = 0; row < bench.height && !stack.isEmpty(); row++) {
            for (int col = 0; col < bench.width && !stack.isEmpty(); col++) {
                int gridSlot = row * 9 + col;
                this.moveItemStackTo(stack, gridSlot, gridSlot + 1, false);
            }
        }
        slot.setChanged();
        updateResult(player);
        return copy;
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (slotId == RESULT_SLOT) {
            if (player instanceof ServerPlayer sp) {
                handleCraftClick(sp, input == ContainerInput.QUICK_MOVE);
                broadcastFullState();
            }
            return;
        }

        // Block any interaction with locked decorative slots
        if (slotId >= 0 && slotId < GUI_SIZE && !isGridSlot(slotId)) {
            broadcastFullState();
            return;
        }

        // Block hotbar swap into locked slots
        if (input == ContainerInput.SWAP && slotId >= 0 && slotId < GUI_SIZE && !isGridSlot(slotId)) {
            broadcastFullState();
            return;
        }

        super.clicked(slotId, button, input, player);
        updateResult(player);
    }

    private void updateResult(Player player) {
        List<ItemStack> grid = readGrid();
        currentMatch = CustomRecipeMatcher.matchGrid("workbench", bench.id, bench.width, bench.height, grid);
        if (currentMatch != null) {
            ItemStack out = CustomItemFactory.buildFromRef(currentMatch.result, player.registryAccess());
            container.setItem(RESULT_SLOT, out);
        } else {
            container.setItem(RESULT_SLOT, ItemStack.EMPTY);
        }
    }

    private void handleCraftClick(ServerPlayer player, boolean shiftClick) {
        updateResult(player);
        if (currentMatch == null) {
            return;
        }

        int maxCrafts = shiftClick ? 64 : 1;
        int crafted = 0;

        while (crafted < maxCrafts && currentMatch != null) {
            ItemStack result = CustomItemFactory.buildFromRef(currentMatch.result, player.registryAccess());
            if (result.isEmpty()) break;

            if (shiftClick) {
                if (!player.getInventory().add(result.copy())) {
                    break;
                }
            } else {
                ItemStack carried = getCarried();
                if (carried.isEmpty()) {
                    setCarried(result);
                } else if (ItemStack.isSameItemSameComponents(carried, result)
                        && carried.getCount() + result.getCount() <= carried.getMaxStackSize()) {
                    carried.grow(result.getCount());
                    setCarried(carried);
                } else {
                    break;
                }
            }

            consumeOneSetOfIngredients();
            crafted++;
            updateResult(player);
        }

        if (crafted > 0) {
            player.level().playSound(null, player.blockPosition(), SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, SoundSource.PLAYERS, 0.7f, 1.0f);
        }
    }

    private void consumeOneSetOfIngredients() {
        for (int row = 0; row < bench.height; row++) {
            for (int col = 0; col < bench.width; col++) {
                int slot = row * 9 + col;
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty()) {
                    stack.shrink(1);
                    if (stack.isEmpty()) {
                        container.setItem(slot, ItemStack.EMPTY);
                    }
                }
            }
        }
    }

    private List<ItemStack> readGrid() {
        List<ItemStack> grid = new ArrayList<>(bench.width * bench.height);
        for (int row = 0; row < bench.height; row++) {
            for (int col = 0; col < bench.width; col++) {
                grid.add(container.getItem(row * 9 + col));
            }
        }
        return grid;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (!player.level().isClientSide()) {
            for (int row = 0; row < bench.height; row++) {
                for (int col = 0; col < bench.width; col++) {
                    int slot = row * 9 + col;
                    ItemStack stack = container.removeItemNoUpdate(slot);
                    if (!stack.isEmpty()) {
                        if (!player.getInventory().add(stack)) {
                            player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), stack));
                        }
                    }
                }
            }
        }
    }
}
