package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.core.Rotations;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Purely server-side clickable chat panel editor for ArmorStands:
 * - Zero blur, zero obstructive center windows: the real 3D ArmorStand stays clearly visible in front of you.
 * - Instant real-time updates on every click via Minecraft 26.4's ClickEvent.Custom -> ServerboundCustomClickActionPacket.
 * - Panel re-renders anchored at the bottom of chat so repeated clicks keep the cursor over the same button.
 *
 * Security hardening:
 * - Zero item slots (item duping / icon stealing is physically impossible).
 * - Server-bound EditSession: client never supplies entity UUIDs.
 * - Every incoming click re-validates distance, dimension, liveness, and mayInteract().
 * - All angle/scale deltas are strictly validated and clamped on the server.
 */
public final class ArmorStandChatEditor {
    public static final Identifier ACTION_PART = Identifier.fromNamespaceAndPath("grwm", "as_part");
    public static final Identifier ACTION_POSE = Identifier.fromNamespaceAndPath("grwm", "as_pose");
    public static final Identifier ACTION_YAW = Identifier.fromNamespaceAndPath("grwm", "as_yaw");
    public static final Identifier ACTION_SCALE = Identifier.fromNamespaceAndPath("grwm", "as_scale");
    public static final Identifier ACTION_TOGGLE = Identifier.fromNamespaceAndPath("grwm", "as_toggle");
    public static final Identifier ACTION_RESET = Identifier.fromNamespaceAndPath("grwm", "as_reset");
    public static final Identifier ACTION_CLOSE = Identifier.fromNamespaceAndPath("grwm", "as_close");

    private static final String SIT_SEAT_TAG = "grwm_seat";
    private static final Map<UUID, EditSession> SESSIONS = new ConcurrentHashMap<>();

    public enum Part {
        HEAD("head", "Голова"),
        BODY("body", "Тело"),
        LEFT_ARM("left_arm", "Л.Рука"),
        RIGHT_ARM("right_arm", "П.Рука"),
        LEFT_LEG("left_leg", "Л.Нога"),
        RIGHT_LEG("right_leg", "П.Нога");

        final String id;
        final String label;

        Part(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static Part byId(String id) {
            for (Part p : values()) {
                if (p.id.equals(id)) return p;
            }
            return HEAD;
        }
    }

    private record EditSession(UUID standId, ServerLevel level, Part part) {
    }

    private ArmorStandChatEditor() {
    }

    public static void open(ServerPlayer player, ArmorStand stand, Part part) {
        if (!isValidTarget(player, stand)) {
            SESSIONS.remove(player.getUUID());
            return;
        }
        SESSIONS.put(player.getUUID(), new EditSession(stand.getUUID(), (ServerLevel) stand.level(), part));
        sendPanel(player, stand, part);
    }

    public static boolean handleCustomClick(ServerPlayer player, Identifier id, Optional<Tag> payload) {
        if (!id.getNamespace().equals("grwm")) {
            return false;
        }
        if (!id.equals(ACTION_PART) && !id.equals(ACTION_POSE) && !id.equals(ACTION_YAW)
                && !id.equals(ACTION_SCALE) && !id.equals(ACTION_TOGGLE)
                && !id.equals(ACTION_RESET) && !id.equals(ACTION_CLOSE)) {
            return false;
        }

        if (id.equals(ACTION_CLOSE)) {
            SESSIONS.remove(player.getUUID());
            player.sendSystemMessage(TextFormatter.format("&7[GRWM] Редактор арморстенда закрыт."));
            playClick(player, 0.9f);
            return true;
        }

        EditSession session = SESSIONS.get(player.getUUID());
        if (session == null) {
            player.sendSystemMessage(TextFormatter.format("&cСессия редактирования закрыта. Нажмите Shift + ПКМ по арморстенду."));
            return true;
        }

        Entity entity = session.level().getEntity(session.standId());
        if (!(entity instanceof ArmorStand stand) || !isValidTarget(player, stand)) {
            SESSIONS.remove(player.getUUID());
            player.sendSystemMessage(TextFormatter.format("&cАрморстенд недоступен или находится слишком далеко."));
            return true;
        }

        CompoundTag tag = payload.filter(t -> t instanceof CompoundTag)
                .map(t -> (CompoundTag) t)
                .orElseGet(CompoundTag::new);

        Part activePart = session.part();
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;

        if (id.equals(ACTION_PART)) {
            activePart = Part.byId(tag.getStringOr("p", activePart.id));
            SESSIONS.put(player.getUUID(), new EditSession(stand.getUUID(), session.level(), activePart));
        } else if (id.equals(ACTION_POSE)) {
            String axis = tag.getStringOr("a", "x");
            boolean reset = tag.getBooleanOr("r", false);
            float delta = clampStep(tag.getFloatOr("d", 0.0f), 45.0f);
            Rotations cur = getPose(stand, activePart);
            float nx = cur.x(), ny = cur.y(), nz = cur.z();
            switch (axis) {
                case "x" -> nx = reset ? 0.0f : wrapAngle(nx + delta);
                case "y" -> ny = reset ? 0.0f : wrapAngle(ny + delta);
                case "z" -> nz = reset ? 0.0f : wrapAngle(nz + delta);
            }
            setPose(stand, activePart, new Rotations(nx, ny, nz));
        } else if (id.equals(ACTION_YAW)) {
            boolean reset = tag.getBooleanOr("r", false);
            float delta = clampStep(tag.getFloatOr("d", 0.0f), 45.0f);
            float nextYaw = reset ? 0.0f : wrapAngle(stand.getYRot() + delta);
            stand.setYRot(nextYaw);
            stand.setYHeadRot(nextYaw);
            stand.setYBodyRot(nextYaw);
        } else if (id.equals(ACTION_SCALE)) {
            boolean reset = tag.getBooleanOr("r", false);
            double delta = clampStep(tag.getFloatOr("d", 0.0f), 0.5f);
            double nextScale = reset ? 1.0 : clampScale(getCurrentScale(stand) + delta, cfg);
            setScale(stand, nextScale);
        } else if (id.equals(ACTION_TOGGLE)) {
            String field = tag.getStringOr("f", "");
            if ("arms".equals(field)) {
                stand.setShowArms(!stand.showArms());
            } else if ("baseplate".equals(field)) {
                stand.setNoBasePlate(stand.showBasePlate());
            }
        } else if (id.equals(ACTION_RESET)) {
            stand.setHeadPose(ArmorStand.DEFAULT_HEAD_POSE);
            stand.setBodyPose(ArmorStand.DEFAULT_BODY_POSE);
            stand.setLeftArmPose(ArmorStand.DEFAULT_LEFT_ARM_POSE);
            stand.setRightArmPose(ArmorStand.DEFAULT_RIGHT_ARM_POSE);
            stand.setLeftLegPose(ArmorStand.DEFAULT_LEFT_LEG_POSE);
            stand.setRightLegPose(ArmorStand.DEFAULT_RIGHT_LEG_POSE);
            setScale(stand, 1.0);
        }

        playClick(player, 1.25f);
        sendPanel(player, stand, activePart);
        return true;
    }

    public static void clearSession(UUID playerId) {
        SESSIONS.remove(playerId);
    }

    public static void clearAll() {
        SESSIONS.clear();
    }

    private static void sendPanel(ServerPlayer player, ArmorStand stand, Part part) {
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        Rotations cur = getPose(stand, part);
        float yaw = wrapAngle(stand.getYRot());
        double scale = getCurrentScale(stand);

        MutableComponent panel = Component.empty();

        // Header
        panel.append(TextFormatter.format("&8━━━━━━ &b&lАрморстенд &8• &f" + part.label + " &8━━━━━━\n"));

        // Row 1: Part selector
        for (int i = 0; i < Part.values().length; i++) {
            Part p = Part.values()[i];
            if (i > 0) panel.append(Component.literal(" "));
            CompoundTag data = new CompoundTag();
            data.putString("p", p.id);
            String label = (p == part ? "&a&l[" + p.label + "]" : "&7[" + p.label + "]");
            panel.append(clickableButton(label, "Выбрать: " + p.label, ACTION_PART, data));
        }
        panel.append(Component.literal("\n"));

        // Row 2-4: X, Y, Z axes
        panel.append(axisRow("&cX", "x", cur.x(), cfg.defaultAngleStep, cfg.fineAngleStep)).append(Component.literal("\n"));
        panel.append(axisRow("&aY", "y", cur.y(), cfg.defaultAngleStep, cfg.fineAngleStep)).append(Component.literal("\n"));
        panel.append(axisRow("&9Z", "z", cur.z(), cfg.defaultAngleStep, cfg.fineAngleStep)).append(Component.literal("\n"));

        // Row 5: Stand Yaw
        panel.append(yawRow(yaw, cfg.defaultAngleStep, cfg.fineAngleStep)).append(Component.literal("\n"));

        // Row 6: Scale (size)
        panel.append(scaleRow(scale, cfg)).append(Component.literal("\n"));

        // Row 7: Toggles, Reset, Close
        CompoundTag armsTag = new CompoundTag();
        armsTag.putString("f", "arms");
        panel.append(clickableButton(
                stand.showArms() ? "&a[Руки: Вкл]" : "&c[Руки: Выкл]",
                "Переключить отображение рук",
                ACTION_TOGGLE, armsTag
        ));
        panel.append(Component.literal(" "));

        CompoundTag plateTag = new CompoundTag();
        plateTag.putString("f", "baseplate");
        panel.append(clickableButton(
                stand.showBasePlate() ? "&a[Плита: Вкл]" : "&c[Плита: Выкл]",
                "Переключить плиту основания",
                ACTION_TOGGLE, plateTag
        ));
        panel.append(Component.literal(" "));

        panel.append(clickableButton("&e[Сброс]", "Сбросить все позы и размер", ACTION_RESET, new CompoundTag()));
        panel.append(Component.literal(" "));
        panel.append(clickableButton("&c[Закрыть]", "Закрыть панель редактирования", ACTION_CLOSE, new CompoundTag()));

        player.sendSystemMessage(panel);
    }

    private static MutableComponent axisRow(String label, String axis, float current, float bigStep, float smallStep) {
        MutableComponent row = TextFormatter.format(" " + label + "&8: ");
        row.append(poseBtn(String.format(Locale.US, "&c[-%.0f]", bigStep), axis, -bigStep, false)).append(Component.literal(" "));
        row.append(poseBtn(String.format(Locale.US, "&6[-%.0f]", smallStep), axis, -smallStep, false)).append(Component.literal(" "));
        row.append(poseBtn("&7[0]", axis, 0, true)).append(Component.literal(" "));
        row.append(poseBtn(String.format(Locale.US, "&e[+%.0f]", smallStep), axis, smallStep, false)).append(Component.literal(" "));
        row.append(poseBtn(String.format(Locale.US, "&a[+%.0f]", bigStep), axis, bigStep, false));
        row.append(TextFormatter.format(String.format(Locale.US, "  &7(%.0f°)", current)));
        return row;
    }

    private static MutableComponent yawRow(float currentYaw, float bigStep, float smallStep) {
        MutableComponent row = TextFormatter.format(" &fПоворот&8: ");
        row.append(yawBtn(String.format(Locale.US, "&c[-%.0f]", bigStep), -bigStep, false)).append(Component.literal(" "));
        row.append(yawBtn(String.format(Locale.US, "&6[-%.0f]", smallStep), -smallStep, false)).append(Component.literal(" "));
        row.append(yawBtn("&7[0]", 0, true)).append(Component.literal(" "));
        row.append(yawBtn(String.format(Locale.US, "&e[+%.0f]", smallStep), smallStep, false)).append(Component.literal(" "));
        row.append(yawBtn(String.format(Locale.US, "&a[+%.0f]", bigStep), bigStep, false));
        row.append(TextFormatter.format(String.format(Locale.US, " &7(%.0f°)", currentYaw)));
        return row;
    }

    private static MutableComponent scaleRow(double currentScale, GrwmConfig.ArmorStandConfig cfg) {
        float step = (float) cfg.scaleStep;
        float bigStep = step * 2.0f;
        MutableComponent row = TextFormatter.format(" &bРазмер&8: ");
        row.append(scaleBtn(String.format(Locale.US, "&c[-%.1f]", bigStep), -bigStep, false)).append(Component.literal(" "));
        row.append(scaleBtn(String.format(Locale.US, "&6[-%.1f]", step), -step, false)).append(Component.literal(" "));
        row.append(scaleBtn("&7[1.0x]", 0, true)).append(Component.literal(" "));
        row.append(scaleBtn(String.format(Locale.US, "&e[+%.1f]", step), step, false)).append(Component.literal(" "));
        row.append(scaleBtn(String.format(Locale.US, "&a[+%.1f]", bigStep), bigStep, false));
        row.append(TextFormatter.format(String.format(Locale.US, " &7(%.2fx)", currentScale)));
        return row;
    }

    private static MutableComponent poseBtn(String text, String axis, float delta, boolean reset) {
        CompoundTag data = new CompoundTag();
        data.putString("a", axis);
        data.putFloat("d", delta);
        data.putBoolean("r", reset);
        String hover = reset ? "Сбросить ось " + axis.toUpperCase() + " в 0°" : String.format(Locale.US, "Изменить ось %s на %+.0f°", axis.toUpperCase(), delta);
        return clickableButton(text, hover, ACTION_POSE, data);
    }

    private static MutableComponent yawBtn(String text, float delta, boolean reset) {
        CompoundTag data = new CompoundTag();
        data.putFloat("d", delta);
        data.putBoolean("r", reset);
        String hover = reset ? "Сбросить поворот в 0°" : String.format(Locale.US, "Повернуть стенд на %+.0f°", delta);
        return clickableButton(text, hover, ACTION_YAW, data);
    }

    private static MutableComponent scaleBtn(String text, float delta, boolean reset) {
        CompoundTag data = new CompoundTag();
        data.putFloat("d", delta);
        data.putBoolean("r", reset);
        String hover = reset ? "Сбросить размер в 1.00x" : String.format(Locale.US, "Изменить размер на %+.2f", delta);
        return clickableButton(text, hover, ACTION_SCALE, data);
    }

    private static MutableComponent clickableButton(String label, String hoverText, Identifier actionId, CompoundTag payload) {
        MutableComponent comp = TextFormatter.format(label);
        comp.withStyle(style -> style
                .withClickEvent(new ClickEvent.Custom(actionId, Optional.of(payload)))
                .withHoverEvent(new HoverEvent.ShowText(TextFormatter.format("&7" + hoverText)))
        );
        return comp;
    }

    private static boolean isValidTarget(ServerPlayer player, ArmorStand stand) {
        if (!stand.isAlive() || stand.isRemoved()) return false;
        if (stand.entityTags().contains(SIT_SEAT_TAG) || stand.isMarker() || stand.isInvisible() || stand.isInvulnerable()) {
            return false;
        }
        if (stand.level() != player.level()) return false;
        if (player.distanceToSqr(stand) > 64.0) return false;
        return player.mayInteract((ServerLevel) stand.level(), stand.blockPosition());
    }

    private static float clampStep(float value, float maxAbs) {
        if (!Float.isFinite(value)) return 0.0f;
        return Math.max(-maxAbs, Math.min(maxAbs, value));
    }

    private static float wrapAngle(float value) {
        if (!Float.isFinite(value)) return 0.0f;
        float wrapped = value % 360.0f;
        if (wrapped > 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    private static double clampScale(double value, GrwmConfig.ArmorStandConfig cfg) {
        if (!Double.isFinite(value)) return 1.0;
        double clamped = Math.max(cfg.minScale, Math.min(cfg.maxScale, value));
        return Math.round(clamped * 100.0) / 100.0;
    }

    private static double getCurrentScale(ArmorStand stand) {
        AttributeInstance attr = stand.getAttribute(Attributes.SCALE);
        return attr != null ? attr.getBaseValue() : 1.0;
    }

    private static void setScale(ArmorStand stand, double value) {
        AttributeInstance attr = stand.getAttribute(Attributes.SCALE);
        if (attr != null) {
            attr.setBaseValue(value);
        }
    }

    private static Rotations getPose(ArmorStand stand, Part part) {
        return switch (part) {
            case HEAD -> stand.getHeadPose();
            case BODY -> stand.getBodyPose();
            case LEFT_ARM -> stand.getLeftArmPose();
            case RIGHT_ARM -> stand.getRightArmPose();
            case LEFT_LEG -> stand.getLeftLegPose();
            case RIGHT_LEG -> stand.getRightLegPose();
        };
    }

    private static void setPose(ArmorStand stand, Part part, Rotations rot) {
        switch (part) {
            case HEAD -> stand.setHeadPose(rot);
            case BODY -> stand.setBodyPose(rot);
            case LEFT_ARM -> stand.setLeftArmPose(rot);
            case RIGHT_ARM -> stand.setRightArmPose(rot);
            case LEFT_LEG -> stand.setLeftLegPose(rot);
            case RIGHT_LEG -> stand.setRightLegPose(rot);
        }
    }

    private static void playClick(ServerPlayer player, float pitch) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.MASTER, 0.35f, pitch);
    }
}
