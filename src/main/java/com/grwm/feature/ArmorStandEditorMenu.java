package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.core.Rotations;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Purely server-side native 6x9 vanilla chest GUI for editing an ArmorStand's
 * head/body/arms/legs pose, rotation, size (Attributes.SCALE), arms, and baseplate.
 *
 * Security hardening:
 * - Never delegates slot mutations to super.clicked() or quickMoveStack() (prevents item duping/stealing).
 * - Clamps all scale changes strictly within server-configured [minScale, maxScale].
 * - Re-validates entity liveness, distance, dimension, and interaction permission on every click.
 * - Releases the edit lock automatically when closed.
 */
public class ArmorStandEditorMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;

    private enum Part {
        HEAD("Голова", Items.PLAYER_HEAD),
        BODY("Тело", Items.IRON_CHESTPLATE),
        LEFT_ARM("Левая рука", Items.STICK),
        RIGHT_ARM("Правая рука", Items.BLAZE_ROD),
        LEFT_LEG("Левая нога", Items.IRON_LEGGINGS),
        RIGHT_LEG("Правая нога", Items.IRON_BOOTS);

        final String label;
        final Item icon;

        Part(String label, Item icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    private final ArmorStand stand;
    private final SimpleContainer guiContainer;
    private Part selectedPart = Part.HEAD;

    public ArmorStandEditorMenu(int syncId, Inventory playerInv, ArmorStand stand) {
        this(syncId, playerInv, stand, new SimpleContainer(GUI_SIZE));
    }

    private ArmorStandEditorMenu(int syncId, Inventory playerInv, ArmorStand stand, SimpleContainer container) {
        super(MenuType.GENERIC_9x6, syncId, playerInv, container, 6);
        this.stand = stand;
        this.guiContainer = container;
        refreshGui();
    }

    @Override
    public boolean stillValid(Player player) {
        if (!stand.isAlive() || stand.isRemoved() || stand.isInvulnerable() || stand.isMarker()) {
            return false;
        }
        if (stand.level() != player.level()) {
            return false;
        }
        if (player.distanceToSqr(stand) > 64.0) {
            return false;
        }
        if (player instanceof ServerPlayer sp && !sp.mayInteract((ServerLevel) stand.level(), stand.blockPosition())) {
            return false;
        }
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
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        // Re-validate before handling any action
        if (!stillValid(serverPlayer)) {
            serverPlayer.closeContainer();
            return;
        }

        // Only process safe direct clicks on top GUI buttons; block all inventory manipulation/dupes
        if (slotId >= 0 && slotId < GUI_SIZE && (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE)) {
            boolean rightClick = (button == 1);
            handleButtonClick(serverPlayer, slotId, rightClick);
            refreshGui();
        }

        // Always re-sync full menu state so client can never desync or hold ghost items
        broadcastFullState();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        ArmorStandManager.releaseLock(stand.getUUID(), player.getUUID());
    }

    private void handleButtonClick(ServerPlayer player, int slot, boolean rightClick) {
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        float angleStep = rightClick ? cfg.fineAngleStep : cfg.defaultAngleStep;

        switch (slot) {
            // Row 0: part selection
            case 1 -> selectPart(player, Part.HEAD);
            case 2 -> selectPart(player, Part.BODY);
            case 3 -> selectPart(player, Part.LEFT_ARM);
            case 4 -> selectPart(player, Part.RIGHT_ARM);
            case 5 -> selectPart(player, Part.LEFT_LEG);
            case 6 -> selectPart(player, Part.RIGHT_LEG);

            // Row 2: X and Y axes
            case 19 -> adjustPose(player, -angleStep, 0, 0);
            case 20 -> resetAxis(player, true, false, false);
            case 21 -> adjustPose(player, angleStep, 0, 0);

            case 23 -> adjustPose(player, 0, -angleStep, 0);
            case 24 -> resetAxis(player, false, true, false);
            case 25 -> adjustPose(player, 0, angleStep, 0);

            // Row 3: Z axis and whole-stand yaw rotation
            case 28 -> adjustPose(player, 0, 0, -angleStep);
            case 29 -> resetAxis(player, false, false, true);
            case 30 -> adjustPose(player, 0, 0, angleStep);

            case 32 -> adjustStandYaw(player, -angleStep);
            case 33 -> setStandYaw(player, 0.0f);
            case 34 -> adjustStandYaw(player, angleStep);

            // Row 4: Scale (size) + Arms toggle
            case 38 -> adjustScale(player, -cfg.scaleStep);
            case 39 -> setScale(player, 1.0);
            case 40 -> adjustScale(player, cfg.scaleStep);
            case 42 -> {
                stand.setShowArms(!stand.showArms());
                playClick(player);
            }

            // Row 5: Baseplate toggle, Reset all, Close
            case 46 -> {
                stand.setNoBasePlate(stand.showBasePlate());
                playClick(player);
            }
            case 49 -> resetAll(player);
            case 52 -> player.closeContainer();
            default -> {
            }
        }
    }

    private void selectPart(ServerPlayer player, Part part) {
        this.selectedPart = part;
        playClick(player);
    }

    private void adjustPose(ServerPlayer player, float dx, float dy, float dz) {
        Rotations cur = getPose(selectedPart);
        Rotations updated = new Rotations(
                wrapAngle(cur.x() + dx),
                wrapAngle(cur.y() + dy),
                wrapAngle(cur.z() + dz)
        );
        setPose(selectedPart, updated);
        playClick(player);
    }

    private void resetAxis(ServerPlayer player, boolean resetX, boolean resetY, boolean resetZ) {
        Rotations cur = getPose(selectedPart);
        Rotations updated = new Rotations(
                resetX ? 0.0f : cur.x(),
                resetY ? 0.0f : cur.y(),
                resetZ ? 0.0f : cur.z()
        );
        setPose(selectedPart, updated);
        playClick(player);
    }

    private void adjustStandYaw(ServerPlayer player, float delta) {
        float nextYaw = wrapAngle(stand.getYRot() + delta);
        setStandYaw(player, nextYaw);
    }

    private void setStandYaw(ServerPlayer player, float yaw) {
        stand.setYRot(yaw);
        stand.setYHeadRot(yaw);
        stand.setYBodyRot(yaw);
        playClick(player);
    }

    private void adjustScale(ServerPlayer player, double delta) {
        double current = getCurrentScale();
        setScale(player, current + delta);
    }

    private void setScale(ServerPlayer player, double target) {
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        double clamped = Math.max(cfg.minScale, Math.min(cfg.maxScale, target));
        clamped = Math.round(clamped * 100.0) / 100.0;
        AttributeInstance attr = stand.getAttribute(Attributes.SCALE);
        if (attr != null) {
            attr.setBaseValue(clamped);
        }
        playClick(player);
    }

    private double getCurrentScale() {
        AttributeInstance attr = stand.getAttribute(Attributes.SCALE);
        return attr != null ? attr.getBaseValue() : 1.0;
    }

    private void resetAll(ServerPlayer player) {
        stand.setHeadPose(ArmorStand.DEFAULT_HEAD_POSE);
        stand.setBodyPose(ArmorStand.DEFAULT_BODY_POSE);
        stand.setLeftArmPose(ArmorStand.DEFAULT_LEFT_ARM_POSE);
        stand.setRightArmPose(ArmorStand.DEFAULT_RIGHT_ARM_POSE);
        stand.setLeftLegPose(ArmorStand.DEFAULT_LEFT_LEG_POSE);
        stand.setRightLegPose(ArmorStand.DEFAULT_RIGHT_LEG_POSE);
        setScale(player, 1.0);
        playClick(player);
    }

    private Rotations getPose(Part part) {
        return switch (part) {
            case HEAD -> stand.getHeadPose();
            case BODY -> stand.getBodyPose();
            case LEFT_ARM -> stand.getLeftArmPose();
            case RIGHT_ARM -> stand.getRightArmPose();
            case LEFT_LEG -> stand.getLeftLegPose();
            case RIGHT_LEG -> stand.getRightLegPose();
        };
    }

    private void setPose(Part part, Rotations rot) {
        switch (part) {
            case HEAD -> stand.setHeadPose(rot);
            case BODY -> stand.setBodyPose(rot);
            case LEFT_ARM -> stand.setLeftArmPose(rot);
            case RIGHT_ARM -> stand.setRightArmPose(rot);
            case LEFT_LEG -> stand.setLeftLegPose(rot);
            case RIGHT_LEG -> stand.setRightLegPose(rot);
        }
    }

    private void refreshGui() {
        ItemStack filler = createButton(Items.GLASS_PANE, " ", List.of(), false);
        for (int i = 0; i < GUI_SIZE; i++) {
            guiContainer.setItem(i, filler.copy());
        }

        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        String stepHint = String.format(Locale.US, "&7ЛКМ: &f±%.0f° &8| &7ПКМ: &f±%.0f°", cfg.defaultAngleStep, cfg.fineAngleStep);

        // Row 0: Part selector buttons (slots 1..6)
        Part[] parts = Part.values();
        for (int i = 0; i < parts.length; i++) {
            Part part = parts[i];
            boolean selected = (part == selectedPart);
            Rotations r = getPose(part);
            String title = (selected ? "&a&l▶ " : "&f") + part.label;
            List<String> lore = List.of(
                    String.format(Locale.US, "&7X: &f%.0f°  &7Y: &f%.0f°  &7Z: &f%.0f°", r.x(), r.y(), r.z()),
                    selected ? "&aВыбрано" : "&eНажмите, чтобы выбрать"
            );
            guiContainer.setItem(1 + i, createButton(part.icon, title, lore, selected));
        }

        Rotations cur = getPose(selectedPart);

        // Row 2: X axis (19-21) and Y axis (23-25)
        guiContainer.setItem(19, createButton(Items.REDSTONE_BLOCK, "&cОсь X: Уменьшить", List.of(stepHint), false));
        guiContainer.setItem(20, createButton(Items.REDSTONE,
                String.format(Locale.US, "&f%s • Ось X: &e%.0f°", selectedPart.label, cur.x()),
                List.of("&7Нажмите, чтобы сбросить X в 0°"), false));
        guiContainer.setItem(21, createButton(Items.EMERALD_BLOCK, "&aОсь X: Увеличить", List.of(stepHint), false));

        guiContainer.setItem(23, createButton(Items.REDSTONE_BLOCK, "&cОсь Y: Уменьшить", List.of(stepHint), false));
        guiContainer.setItem(24, createButton(Items.EMERALD,
                String.format(Locale.US, "&f%s • Ось Y: &e%.0f°", selectedPart.label, cur.y()),
                List.of("&7Нажмите, чтобы сбросить Y в 0°"), false));
        guiContainer.setItem(25, createButton(Items.EMERALD_BLOCK, "&aОсь Y: Увеличить", List.of(stepHint), false));

        // Row 3: Z axis (28-30) and Stand rotation (32-34)
        guiContainer.setItem(28, createButton(Items.REDSTONE_BLOCK, "&cОсь Z: Уменьшить", List.of(stepHint), false));
        guiContainer.setItem(29, createButton(Items.LAPIS_LAZULI,
                String.format(Locale.US, "&f%s • Ось Z: &e%.0f°", selectedPart.label, cur.z()),
                List.of("&7Нажмите, чтобы сбросить Z в 0°"), false));
        guiContainer.setItem(30, createButton(Items.EMERALD_BLOCK, "&aОсь Z: Увеличить", List.of(stepHint), false));

        guiContainer.setItem(32, createButton(Items.ARROW, "&eПовернуть влево", List.of(stepHint), false));
        guiContainer.setItem(33, createButton(Items.COMPASS,
                String.format(Locale.US, "&fПоворот стенда: &e%.0f°", wrapAngle(stand.getYRot())),
                List.of("&7Нажмите, чтобы сбросить в 0°"), false));
        guiContainer.setItem(34, createButton(Items.SPECTRAL_ARROW, "&eПовернуть вправо", List.of(stepHint), false));

        // Row 4: Scale (38-40) and Arms toggle (42)
        double scale = getCurrentScale();
        guiContainer.setItem(38, createButton(Items.BROWN_MUSHROOM,
                String.format(Locale.US, "&cУменьшить размер (-%.2f)", cfg.scaleStep),
                List.of(String.format(Locale.US, "&7Минимум: &f%.2fx", cfg.minScale)), false));
        guiContainer.setItem(39, createButton(Items.AMETHYST_SHARD,
                String.format(Locale.US, "&bРазмер: &f%.2fx", scale),
                List.of(
                        String.format(Locale.US, "&7Диапазон: &f%.2fx .. %.2fx", cfg.minScale, cfg.maxScale),
                        "&7Нажмите, чтобы сбросить в 1.00x"
                ), false));
        guiContainer.setItem(40, createButton(Items.RED_MUSHROOM,
                String.format(Locale.US, "&aУвеличить размер (+%.2f)", cfg.scaleStep),
                List.of(String.format(Locale.US, "&7Максимум: &f%.2fx", cfg.maxScale)), false));

        guiContainer.setItem(42, createButton(Items.ARMOR_STAND,
                "&fРуки: " + (stand.showArms() ? "&aВкл" : "&cВыкл"),
                List.of("&7Нажмите, чтобы переключить"), stand.showArms()));

        // Row 5: Baseplate (46), Reset all (49), Close (52)
        guiContainer.setItem(46, createButton(Items.SMOOTH_STONE_SLAB,
                "&fПлита основания: " + (stand.showBasePlate() ? "&aВкл" : "&cВыкл"),
                List.of("&7Нажмите, чтобы переключить"), stand.showBasePlate()));
        guiContainer.setItem(49, createButton(Items.MILK_BUCKET,
                "&eСбросить позу и размер",
                List.of("&7Вернёт стандартные позы и размер 1.00x"), false));
        guiContainer.setItem(52, createButton(Items.BARRIER, "&cЗакрыть", List.of(), false));
    }

    private static ItemStack createButton(Item item, String name, List<String> loreLines, boolean glint) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.format(name));
        if (!loreLines.isEmpty()) {
            List<Component> lore = new ArrayList<>(loreLines.size());
            for (String line : loreLines) {
                lore.add(TextFormatter.format(line));
            }
            stack.set(DataComponents.LORE, new ItemLore(lore));
        }
        if (glint) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return stack;
    }

    private static float wrapAngle(float angle) {
        float wrapped = angle % 360.0f;
        if (wrapped > 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    private void playClick(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.MASTER, 0.4f, 1.2f);
    }
}
