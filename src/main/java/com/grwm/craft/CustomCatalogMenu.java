package com.grwm.craft;

import com.grwm.enchants.AncientEnchantments;
import com.grwm.fletching.BowEnchantments;
import com.grwm.util.TextFormatter;
import com.grwm.weapons.CustomWeaponsManager;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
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
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.ArrayList;
import java.util.List;

/**
 * Paginated 6x9 native catalog GUI (/cc catalog and /recipes):
 * - Left-click (admin/creative): take 1 item (Shift+click: full stack)
 * - Right-click (all players, or left-click in survival): inspect crafting recipe or how to obtain
 */
public class CustomCatalogMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;
    private static final int PAGE_SIZE = 45;
    private static final int PREV_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_SLOT = 53;

    private record CatalogEntry(ItemStack stack, CustomRecipeViewMenu.RecipeDisplay recipeDisplay) {}

    private final SimpleContainer container;
    private final List<CatalogEntry> allEntries;
    private final boolean canGive;
    private int page = 0;

    public static void open(ServerPlayer player) {
        open(player, true);
    }

    public static void open(ServerPlayer player, boolean canGive) {
        HolderLookup.Provider registries = player.registryAccess();
        List<CatalogEntry> entries = new ArrayList<>();

        for (CraftModels.WorkbenchDef bench : CraftStorage.getWorkbenches()) {
            ItemStack st = CustomItemFactory.buildWorkbenchItem(bench, 1);
            entries.add(new CatalogEntry(st, buildRecipeForRef("workbench", bench.id, st, registries,
                    List.of("&7Кастомный верстак &b" + bench.width + "x" + bench.height,
                            "&7Настройте рецепт крафта в &f/cc&7 или выдайте через &f/cc give " + bench.id))));
        }

        for (CraftModels.CustomItemDef item : CraftStorage.getItems()) {
            ItemStack st = CustomItemFactory.buildCustomItem(item, 1, registries);
            entries.add(new CatalogEntry(st, buildRecipeForRef("custom", item.id, st, registries,
                    List.of("&7Кастомный предмет GRWM.",
                            "&7Рецепт крафта не задан (настройте в &f/cc&7)."))));
        }

        for (BowEnchantments.BowEnchantDef ench : BowEnchantments.ALL) {
            ItemStack st = BowEnchantments.createEnchantedBook(registries, ench.key(), ench.maxLevel());
            entries.add(new CatalogEntry(st, new CustomRecipeViewMenu.RecipeDisplay(
                    st, "Стол лучника", new ItemStack(Items.FLETCHING_TABLE), 0, 0, List.of(),
                    bowObtainLines(ench.key())
            )));
        }

        for (AncientEnchantments.AncientDef ench : AncientEnchantments.ALL) {
            ItemStack st = AncientEnchantments.createAncientBook(registries, ench.key(), 1);
            entries.add(new CatalogEntry(st, new CustomRecipeViewMenu.RecipeDisplay(
                    st, "Древний гримуар", new ItemStack(Items.CHEST), 0, 0, List.of(),
                    ancientObtainLines(ench.key())
            )));
        }

        // Built-in unique swords with visual 3x3 crafting recipes
        ItemStack crimson = CustomWeaponsManager.createCrimsonBlade();
        entries.add(new CatalogEntry(crimson, new CustomRecipeViewMenu.RecipeDisplay(
                crimson,
                "Верстак 3x3",
                new ItemStack(Items.CRAFTING_TABLE),
                3, 3,
                List.of(
                        ItemStack.EMPTY, new ItemStack(Items.REDSTONE_BLOCK), ItemStack.EMPTY,
                        new ItemStack(Items.GHAST_TEAR), new ItemStack(Items.NETHERITE_SWORD), new ItemStack(Items.GHAST_TEAR),
                        new ItemStack(Items.BLAZE_POWDER), new ItemStack(Items.NETHERITE_INGOT), new ItemStack(Items.BLAZE_POWDER)
                ),
                List.of("&7Форменный рецепт в обычном верстаке 3x3")
        )));

        ItemStack abyss = CustomWeaponsManager.createAbyssBlade();
        entries.add(new CatalogEntry(abyss, new CustomRecipeViewMenu.RecipeDisplay(
                abyss,
                "Верстак 3x3",
                new ItemStack(Items.CRAFTING_TABLE),
                3, 3,
                List.of(
                        ItemStack.EMPTY, new ItemStack(Items.ECHO_SHARD), ItemStack.EMPTY,
                        new ItemStack(Items.CRYING_OBSIDIAN), new ItemStack(Items.NETHERITE_SWORD), new ItemStack(Items.CRYING_OBSIDIAN),
                        new ItemStack(Items.ENDER_EYE), new ItemStack(Items.NETHERITE_INGOT), new ItemStack(Items.ENDER_EYE)
                ),
                List.of("&7Форменный рецепт в обычном верстаке 3x3")
        )));

        player.openMenu(new SimpleMenuProvider(
                (syncId, inv, p) -> new CustomCatalogMenu(syncId, inv, entries, canGive),
                TextFormatter.format("&8Каталог предметов и крафтов GRWM")
        ));
    }

    private static CustomRecipeViewMenu.RecipeDisplay buildRecipeForRef(
            String refType, String refId, ItemStack targetStack, HolderLookup.Provider registries, List<String> fallbackLines) {
        for (CraftModels.CustomRecipeDef rec : CraftStorage.getRecipes()) {
            if (rec.result == null) continue;
            String rt = rec.result.type != null ? rec.result.type : "vanilla";
            if (!refType.equals(rt) || !refId.equals(rec.result.id)) continue;

            ItemStack resultStack = CustomItemFactory.buildFromRef(rec.result, registries);
            if (resultStack.isEmpty()) resultStack = targetStack.copy();

            String station = rec.station != null ? rec.station : "crafting_3x3";
            return switch (station) {
                case "furnace", "blast_furnace", "smoker", "stonecutter" -> {
                    CraftModels.ItemRef inRef = (rec.ingredients != null && !rec.ingredients.isEmpty()) ? rec.ingredients.get(0) : null;
                    ItemStack in = inRef != null ? CustomItemFactory.buildFromRef(inRef, registries) : ItemStack.EMPTY;
                    ItemStack icon = switch (station) {
                        case "blast_furnace" -> new ItemStack(Items.BLAST_FURNACE);
                        case "smoker" -> new ItemStack(Items.SMOKER);
                        case "stonecutter" -> new ItemStack(Items.STONECUTTER);
                        default -> new ItemStack(Items.FURNACE);
                    };
                    String title = switch (station) {
                        case "blast_furnace" -> "Плавильная печь";
                        case "smoker" -> "Коптильня";
                        case "stonecutter" -> "Камнерез";
                        default -> "Печь";
                    };
                    yield new CustomRecipeViewMenu.RecipeDisplay(resultStack, title, icon, 1, 1, List.of(in),
                            List.of("&7Время: &f" + (rec.cookingTime / 20) + " сек.", "&7Опыт: &f" + rec.experience));
                }
                case "anvil" -> {
                    CraftModels.ItemRef lRef = (rec.ingredients != null && rec.ingredients.size() > 0) ? rec.ingredients.get(0) : null;
                    CraftModels.ItemRef rRef = (rec.ingredients != null && rec.ingredients.size() > 1) ? rec.ingredients.get(1) : null;
                    ItemStack left = lRef != null ? CustomItemFactory.buildFromRef(lRef, registries) : ItemStack.EMPTY;
                    ItemStack right = rRef != null ? CustomItemFactory.buildFromRef(rRef, registries) : ItemStack.EMPTY;
                    yield new CustomRecipeViewMenu.RecipeDisplay(resultStack, "Наковальня", new ItemStack(Items.ANVIL),
                            2, 1, List.of(left, right),
                            List.of("&7Стоимость: &a" + Math.max(1, rec.anvilCost) + " ур. опыта"));
                }
                case "workbench", "custom_workbench" -> {
                    CraftModels.WorkbenchDef wb = CraftStorage.getWorkbench(rec.workbenchId);
                    int w = wb != null ? wb.width : Math.max(1, rec.gridWidth);
                    int h = wb != null ? wb.height : Math.max(1, rec.gridHeight);
                    ItemStack icon = wb != null ? CustomItemFactory.buildWorkbenchItem(wb, 1) : new ItemStack(Items.CRAFTING_TABLE);
                    String title = wb != null ? wb.name : ("Верстак " + w + "x" + h);
                    List<ItemStack> grid = buildGridStacks(rec, w, h, registries);
                    yield new CustomRecipeViewMenu.RecipeDisplay(resultStack, title, icon, w, h, grid,
                            List.of("&7Сетка &b" + w + "x" + h + (rec.shapeless ? " &7(бесформенный)" : " &7(форменный)")));
                }
                default -> {
                    int w = Math.max(1, Math.min(3, rec.gridWidth > 0 ? rec.gridWidth : 3));
                    int h = Math.max(1, Math.min(3, rec.gridHeight > 0 ? rec.gridHeight : 3));
                    List<ItemStack> grid = buildGridStacks(rec, w, h, registries);
                    yield new CustomRecipeViewMenu.RecipeDisplay(resultStack, "Верстак 3x3", new ItemStack(Items.CRAFTING_TABLE),
                            w, h, grid,
                            List.of(rec.shapeless ? "&7Бесформенный рецепт (верстак 3x3)" : "&7Форменный рецепт (верстак 3x3)"));
                }
            };
        }
        return new CustomRecipeViewMenu.RecipeDisplay(targetStack, "Получение", new ItemStack(Items.BOOK), 0, 0, List.of(), fallbackLines);
    }

    private static List<ItemStack> buildGridStacks(CraftModels.CustomRecipeDef rec, int w, int h, HolderLookup.Provider registries) {
        List<ItemStack> out = new ArrayList<>(w * h);
        for (int i = 0; i < w * h; i++) {
            CraftModels.ItemRef ref = (rec.ingredients != null && i < rec.ingredients.size()) ? rec.ingredients.get(i) : null;
            out.add(ref != null ? CustomItemFactory.buildFromRef(ref, registries) : ItemStack.EMPTY);
        }
        return out;
    }

    private static List<String> bowObtainLines(ResourceKey<Enchantment> key) {
        if (key.equals(BowEnchantments.TRIPLE_SHOT)) {
            return List.of(
                    "&7Накладывается на лук в &fСтоле лучника&7 или находится в данжах.",
                    "&7Выпускает 3 стрелы вертикальным веером.",
                    "&cКонфликт: &7Молниеносность."
            );
        }
        if (key.equals(BowEnchantments.LIGHTNING)) {
            return List.of(
                    "&7Накладывается на лук в &fСтоле лучника&7 или находится в данжах.",
                    "&7Шанс ударить молнией в цель.",
                    "&cКонфликт: &7Тройной выстрел."
            );
        }
        return List.of(
                "&7Накладывается на лук в &fСтоле лучника&7 или находится в данжах.",
                "&7Замораживает и замедляет цель при попадании.",
                "&cКонфликт: &7Воспламенение."
        );
    }

    private static List<String> ancientObtainLines(ResourceKey<Enchantment> key) {
        if (key.equals(AncientEnchantments.AUTO_SMELT)) {
            return List.of("&7Кирка (ур. 1). Редко в сундуках крепостей и бастионов Незера.", "&cКонфликт: &7Шёлковое касание.");
        }
        if (key.equals(AncientEnchantments.RESONANCE)) {
            return List.of("&7Кирка (ур. 1). Редко в подземных данжах, шахтах и древних городах.");
        }
        if (key.equals(AncientEnchantments.DESTROYER)) {
            return List.of("&7Кирка (ур. 1-3). Ультраредко по миру, с элитных мобов и чаще в городах Энда.",
                    "&7Прокачка ур. 2-3: наковальня + Незеритовое улучшение (опыт x2).");
        }
        if (key.equals(AncientEnchantments.TORCHBEARER)) {
            return List.of("&7Кирка (ур. 1). Редко в подземных данжах и заброшенных шахтах.");
        }
        if (key.equals(AncientEnchantments.LUMBERJACK)) {
            return List.of("&7Топор (ур. 1). Редко в лесных особняках, хижинах и аванпостах.");
        }
        if (key.equals(AncientEnchantments.SILKWORM)) {
            return List.of("&7Топор (ур. 1). Редко в деревнях и заброшенных шахтах.");
        }
        if (key.equals(AncientEnchantments.EXECUTIONER)) {
            return List.of("&7Топор (ур. 1-3). Ультраредко по миру, чаще в Бастионах и Древних городах.",
                    "&7Прокачка ур. 2-3: наковальня + Незеритовое улучшение (опыт x2).",
                    "&cКонфликт: &7Острота, Небесная кара.");
        }
        if (key.equals(AncientEnchantments.TOMAHAWK)) {
            return List.of("&7Топор (ур. 1-3). Редко в подводных руинах, кораблях и сокровищницах.",
                    "&7ПКМ без Shift — бросок по дуге; ур. 2-3: дальность и точность.",
                    "&7Прокачка ур. 2-3: наковальня + Незеритовое улучшение (зависит от цены наковальни).");
        }
        if (key.equals(AncientEnchantments.VAMPIRISM)) {
            return List.of("&7Меч (ур. 1). Редко в храмах пустыни, джунглей и спавнерах.");
        }
        if (key.equals(AncientEnchantments.PARRY)) {
            return List.of("&7Меч (ур. 1). Редко в крепостях Незера, аванпостах и Дворцах испытаний.");
        }
        return List.of("&7Меч (ур. 1). Редко в лесных особняках, шахтах и подводных крепостях.");
    }

    private CustomCatalogMenu(int syncId, Inventory playerInv, List<CatalogEntry> entries, boolean canGive) {
        this(syncId, playerInv, entries, canGive, new SimpleContainer(GUI_SIZE));
    }

    private CustomCatalogMenu(int syncId, Inventory playerInv, List<CatalogEntry> entries, boolean canGive, SimpleContainer container) {
        super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
        this.container = container;
        this.allEntries = entries;
        this.canGive = canGive;
        renderPage();
    }

    private void renderPage() {
        for (int i = 0; i < PAGE_SIZE; i++) {
            int idx = page * PAGE_SIZE + i;
            if (idx < allEntries.size()) {
                CatalogEntry e = allEntries.get(idx);
                ItemStack icon = e.stack.copy();
                ItemLore oldLore = icon.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
                List<Component> lines = new ArrayList<>(oldLore.lines());
                boolean hasRecipe = e.recipeDisplay.gridItems() != null && !e.recipeDisplay.gridItems().isEmpty();
                lines.add(TextFormatter.formatNoItalic(hasRecipe
                        ? "&eПКМ &7— посмотреть крафт"
                        : "&eПКМ &7— как получить"));
                if (canGive) {
                    lines.add(TextFormatter.formatNoItalic("&aЛКМ &7— взять предмет &8(Shift+ЛКМ — стак)"));
                }
                icon.set(DataComponents.LORE, new ItemLore(lines));
                container.setItem(i, icon);
            } else {
                container.setItem(i, ItemStack.EMPTY);
            }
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
        info.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&eПКМ &7по предмету — крафт / как получить"),
                TextFormatter.formatNoItalic(canGive ? "&aЛКМ &7— взять 1 шт., &aShift+ЛКМ &7— стак" : "&7Режим просмотра рецептов")
        )));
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
                    CatalogEntry entry = allEntries.get(idx);
                    // Right-click (button == 1) OR non-admin survival click -> open recipe/obtain viewer
                    if (button == 1 || !canGive) {
                        sp.level().playSound(null, sp.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.7f, 1.1f);
                        CustomRecipeViewMenu.open(sp, entry.recipeDisplay, canGive);
                        return;
                    }
                    ItemStack give = entry.stack.copy();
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
