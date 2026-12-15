package com.grwm.fletching;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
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
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.List;

/**
 * Native 3x9 Enchanting-style GUI for the Fletching Table:
 * - Slot 10: Bow input slot (only accepts bows)
 * - Slots 12, 14, 16: 3 bow enchantment books (Тройной выстрел, Молниеносность, Заморозка)
 * - Enforces mutual exclusivity (Тройной выстрел <-> Молниеносность, Заморозка <-> Воспламенение).
 * - Zero italics on all GUI items and zero dupe surface.
 */
public class FletchingTableMenu extends ChestMenu {
    private static final int GUI_SIZE = 27;
    private static final int BOW_SLOT = 10;
    private static final int[] ENCHANT_SLOTS = {12, 14, 16};

    private final SimpleContainer container;
    private final Player viewer;

    public FletchingTableMenu(int syncId, Inventory playerInv) {
        this(syncId, playerInv, new SimpleContainer(GUI_SIZE));
    }

    private FletchingTableMenu(int syncId, Inventory playerInv, SimpleContainer container) {
        super(MenuType.GENERIC_9x3, syncId, playerInv, container, 3);
        this.container = container;
        this.viewer = playerInv.player;
        refreshGui();
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.index == BOW_SLOT || slot.index >= GUI_SIZE;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < GUI_SIZE) {
            if (index != BOW_SLOT) {
                return ItemStack.EMPTY;
            }
            Slot slot = this.slots.get(BOW_SLOT);
            if (!slot.hasItem()) return ItemStack.EMPTY;
            ItemStack stack = slot.getItem();
            ItemStack copy = stack.copy();
            if (!this.moveItemStackTo(stack, GUI_SIZE, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
            slot.setChanged();
            refreshGui();
            return copy;
        }

        Slot slot = this.slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        if (!(stack.getItem() instanceof BowItem)) {
            return ItemStack.EMPTY;
        }
        ItemStack copy = stack.copy();
        if (!this.moveItemStackTo(stack, BOW_SLOT, BOW_SLOT + 1, false)) {
            return ItemStack.EMPTY;
        }
        slot.setChanged();
        refreshGui();
        return copy;
    }

    @Override
    public void clicked(int slotId, int button, ContainerInput input, Player player) {
        for (int i = 0; i < ENCHANT_SLOTS.length; i++) {
            if (slotId == ENCHANT_SLOTS[i]) {
                if (player instanceof ServerPlayer sp && (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE)) {
                    tryUpgradeBow(sp, BowEnchantments.ALL.get(i));
                    refreshGui();
                }
                broadcastFullState();
                return;
            }
        }

        if (slotId >= 0 && slotId < GUI_SIZE && slotId != BOW_SLOT) {
            broadcastFullState();
            return;
        }

        if (slotId == BOW_SLOT && input == ContainerInput.PICKUP) {
            ItemStack carried = getCarried();
            if (!carried.isEmpty() && !(carried.getItem() instanceof BowItem)) {
                broadcastFullState();
                return;
            }
        }
        if (slotId == BOW_SLOT && input == ContainerInput.SWAP) {
            broadcastFullState();
            return;
        }

        super.clicked(slotId, button, input, player);
        refreshGui();
    }

    private void tryUpgradeBow(ServerPlayer player, BowEnchantments.BowEnchantDef def) {
        ItemStack bow = container.getItem(BOW_SLOT);
        if (bow.isEmpty() || !(bow.getItem() instanceof BowItem)) {
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.6f, 1.0f);
            return;
        }

        if (def.incompatibleWith() != null
                && BowEnchantments.getLevel(bow, player.registryAccess(), def.incompatibleWith()) > 0) {
            player.sendSystemMessage(TextFormatter.format("&cНесовместимо с чарой «" + def.incompatibleName() + "»!"));
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.6f, 1.0f);
            return;
        }

        int currentLvl = BowEnchantments.getLevel(bow, player.registryAccess(), def.key());
        if (currentLvl >= def.maxLevel()) {
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.6f, 1.0f);
            return;
        }

        int nextLvl = currentLvl + 1;
        int xpCost = calculateXpCost(bow, nextLvl);
        boolean creative = player.getAbilities().instabuild;

        if (!creative && player.experienceLevel < xpCost) {
            player.sendSystemMessage(TextFormatter.format("&cНедостаточно опыта! Требуется &e" + xpCost + " ур. &c(у вас: " + player.experienceLevel + " ур.)"));
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.6f, 1.0f);
            return;
        }

        var holderOpt = BowEnchantments.lookup(player.registryAccess(), def.key());
        if (holderOpt.isEmpty()) {
            return;
        }

        ItemEnchantments existing = bow.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(existing);
        mutable.set(holderOpt.get(), nextLvl);
        bow.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
        container.setItem(BOW_SLOT, bow);

        if (!creative) {
            player.giveExperienceLevels(-xpCost);
        }

        player.level().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
        player.sendSystemMessage(TextFormatter.format("&aЛук улучшен: &b" + def.displayName() + " " + roman(nextLvl) + " &7(-" + xpCost + " ур.)"));
    }

    public static int calculateXpCost(ItemStack bow, int targetLevel) {
        GrwmConfig.FletchingConfig cfg = GrwmMod.getConfig().fletching;
        ItemEnchantments enchs = bow.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        int enchantCount = enchs.size();
        int totalLevels = 0;
        for (var entry : enchs.entrySet()) {
            totalLevels += entry.getIntValue();
        }
        return cfg.baseXpCost
                + (enchantCount * cfg.perExistingEnchantCost)
                + (totalLevels * cfg.perExistingLevelCost)
                + (targetLevel * cfg.perTargetLevelCost);
    }

    private void refreshGui() {
        ItemStack filler = new ItemStack(Items.STAINED_GLASS_PANE.gray());
        filler.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic(" "));
        for (int i = 0; i < GUI_SIZE; i++) {
            if (i != BOW_SLOT) {
                container.setItem(i, filler.copy());
            }
        }

        ItemStack bow = container.getItem(BOW_SLOT);
        boolean hasBow = !bow.isEmpty() && bow.getItem() instanceof BowItem;

        ItemStack hint = new ItemStack(Items.FLETCHING_TABLE);
        hint.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&bПоложите лук в слот ниже"));
        hint.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Чем больше чар на луке,"),
                TextFormatter.formatNoItalic("&7тем дороже следующее улучшение.")
        )));
        container.setItem(1, hint);

        for (int i = 0; i < BowEnchantments.ALL.size(); i++) {
            BowEnchantments.BowEnchantDef def = BowEnchantments.ALL.get(i);
            boolean blocked = hasBow && def.incompatibleWith() != null
                    && BowEnchantments.getLevel(bow, viewer.registryAccess(), def.incompatibleWith()) > 0;

            ItemStack icon = new ItemStack(blocked ? Items.BARRIER : (hasBow ? Items.ENCHANTED_BOOK : Items.BOOK));
            List<Component> lore = new ArrayList<>();
            lore.add(TextFormatter.formatNoItalic("&7" + def.description()));
            lore.add(Component.empty());

            if (!hasBow) {
                icon.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&7" + def.displayName()));
                lore.add(TextFormatter.formatNoItalic("&eПоложите лук слева, чтобы увидеть цену"));
            } else if (blocked) {
                icon.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&c" + def.displayName() + " (Заблокировано)"));
                lore.add(TextFormatter.formatNoItalic("&c✘ Несовместимо с: &f" + def.incompatibleName()));
            } else {
                int curLvl = BowEnchantments.getLevel(bow, viewer.registryAccess(), def.key());
                if (curLvl >= def.maxLevel()) {
                    icon.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&a" + def.displayName() + " &7(МАКС)"));
                    lore.add(TextFormatter.formatNoItalic("&a✔ Максимальный уровень достигнут"));
                } else {
                    int nextLvl = curLvl + 1;
                    int cost = calculateXpCost(bow, nextLvl);
                    boolean canAfford = viewer.getAbilities().instabuild || viewer.experienceLevel >= cost;
                    String levelText = curLvl > 0
                            ? roman(curLvl) + " → " + roman(nextLvl)
                            : roman(nextLvl);
                    icon.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&b&l" + def.displayName() + " &f" + levelText));
                    lore.add(TextFormatter.formatNoItalic("&7Стоимость: " + (canAfford ? "&a" : "&c") + cost + " ур. опыта"));
                    lore.add(TextFormatter.formatNoItalic(canAfford ? "&a▶ Нажмите, чтобы зачаровать" : "&c✘ Недостаточно опыта (у вас " + viewer.experienceLevel + " ур.)"));
                }
            }

            icon.set(DataComponents.LORE, new ItemLore(lore));
            container.setItem(ENCHANT_SLOTS[i], icon);
        }
    }

    private static String roman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            default -> String.valueOf(n);
        };
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (!player.level().isClientSide()) {
            ItemStack bow = container.removeItemNoUpdate(BOW_SLOT);
            if (!bow.isEmpty()) {
                if (!player.getInventory().add(bow)) {
                    player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), bow));
                }
            }
        }
    }
}
