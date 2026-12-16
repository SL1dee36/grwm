package com.grwm.craft;

import com.grwm.boss.LeviathanItems;
import com.grwm.dimensions.DimensionItems;
import com.grwm.enchants.AncientEnchantments;
import com.grwm.fletching.BowEnchantments;
import com.grwm.util.TextFormatter;
import com.grwm.weapons.CustomWeaponsManager;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Paginated 6x9 native catalog GUI (/cc catalog) for admins/creative players
 * to browse and grab any custom item or custom workbench in 1 click.
 */
public class CustomCatalogMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;
    private static final int PAGE_SIZE = 45;
    private static final int PREV_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_SLOT = 53;

    private final SimpleContainer container;
    private final List<ItemStack> allEntries;
    private int page = 0;

    public static void open(ServerPlayer player) {
        List<ItemStack> entries = new ArrayList<>();
        for (CraftModels.WorkbenchDef bench : CraftStorage.getWorkbenches()) {
            entries.add(CustomItemFactory.buildWorkbenchItem(bench, 1));
        }
        for (CraftModels.CustomItemDef item : CraftStorage.getItems()) {
            entries.add(CustomItemFactory.buildCustomItem(item, 1, player.registryAccess()));
        }
        for (BowEnchantments.BowEnchantDef ench : BowEnchantments.ALL) {
            entries.add(BowEnchantments.createEnchantedBook(player.registryAccess(), ench.key(), ench.maxLevel()));
        }
        for (AncientEnchantments.AncientDef ench : AncientEnchantments.ALL) {
            entries.add(AncientEnchantments.createAncientBook(player.registryAccess(), ench.key(), 1));
        }
        entries.add(LeviathanItems.createScale(1));
        entries.add(LeviathanItems.createMeat(1));
        entries.add(LeviathanItems.createUpgrade(1));
        entries.add(DimensionItems.createCavernFrame(1));
        entries.add(DimensionItems.createCavernTablet(1));
        entries.add(CustomWeaponsManager.createCrimsonBlade());
        entries.add(CustomWeaponsManager.createAbyssBlade());

        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new CustomCatalogMenu(syncId, inv, entries),
                TextFormatter.format("&8Каталог кастомных предметов GRWM")
        ));
    }

    private CustomCatalogMenu(int syncId, Inventory playerInv, List<ItemStack> entries) {
        this(syncId, playerInv, entries, new SimpleContainer(GUI_SIZE));
    }

    private CustomCatalogMenu(int syncId, Inventory playerInv, List<ItemStack> entries, SimpleContainer container) {
        super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
        this.container = container;
        this.allEntries = entries;
        renderPage();
    }

    private void renderPage() {
        for (int i = 0; i < PAGE_SIZE; i++) {
            int idx = page * PAGE_SIZE + i;
            container.setItem(i, idx < allEntries.size() ? allEntries.get(idx).copy() : ItemStack.EMPTY);
        }

        ItemStack filler = new ItemStack(Items.STAINED_GLASS_PANE.gray());
        filler.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(" "));
        for (int i = PAGE_SIZE; i < GUI_SIZE; i++) {
            container.setItem(i, filler.copy());
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) allEntries.size() / PAGE_SIZE));

        if (page > 0) {
            ItemStack prev = new ItemStack(Items.ARROW);
            prev.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&e← Предыдущая страница"));
            container.setItem(PREV_SLOT, prev);
        }

        ItemStack info = new ItemStack(Items.BOOK);
        info.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bСтраница " + (page + 1) + " / " + totalPages + " &7(" + allEntries.size() + " шт.)"));
        container.setItem(INFO_SLOT, info);

        if ((page + 1) * PAGE_SIZE < allEntries.size()) {
            ItemStack next = new ItemStack(Items.ARROW);
            next.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&eСледующая страница →"));
            container.setItem(NEXT_SLOT, next);
        }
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
        if (!(player instanceof ServerPlayer sp)) {
            return;
        }
        if (slotId >= 0 && slotId < GUI_SIZE && (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE)) {
            if (slotId == PREV_SLOT && page > 0) {
                page--;
                renderPage();
            } else if (slotId == NEXT_SLOT && (page + 1) * PAGE_SIZE < allEntries.size()) {
                page++;
                renderPage();
            } else if (slotId < PAGE_SIZE) {
                int idx = page * PAGE_SIZE + slotId;
                if (idx < allEntries.size()) {
                    ItemStack give = allEntries.get(idx).copy();
                    if (input == ContainerInput.QUICK_MOVE) {
                        give.setCount(give.getMaxStackSize());
                    }
                    sp.getInventory().add(give);
                    sp.level().playSound(null, sp.blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.4f, 1.3f);
                }
            }
        }
        broadcastFullState();
    }
}
