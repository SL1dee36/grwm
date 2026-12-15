package com.grwm.feature;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import net.minecraft.core.Holder;
import net.minecraft.core.Rotations;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.input.BooleanInput;
import net.minecraft.server.dialog.input.NumberRangeInput;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Purely server-side native Minecraft 26.4 Dialogs API editor for ArmorStands:
 * - Real native sliders (NumberRangeInput) for X/Y/Z pose angles, stand yaw, and size (Attributes.SCALE)
 * - Real native checkboxes (BooleanInput) for arms and baseplate
 * - Body part selector buttons (Head, Body, Left/Right Arm, Left/Right Leg)
 * - Transparent dialog backdrop so the real 3D ArmorStand is visible live behind the UI
 *
 * Security hardening:
 * - Zero item slots: item duping / icon stealing is physically impossible.
 * - Server-bound EditSession: client never supplies entity UUIDs.
 * - Every incoming CustomClickAction packet re-validates distance, dimension, liveness, and mayInteract().
 * - All slider values are checked for finite numbers and clamped strictly to server limits.
 */
public final class ArmorStandDialogEditor {
    public static final Identifier ACTION_APPLY = Identifier.fromNamespaceAndPath("grwm", "as_apply");
    public static final Identifier ACTION_PART = Identifier.fromNamespaceAndPath("grwm", "as_part");
    public static final Identifier ACTION_RESET = Identifier.fromNamespaceAndPath("grwm", "as_reset");
    public static final Identifier ACTION_CLOSE = Identifier.fromNamespaceAndPath("grwm", "as_close");

    private static final String SIT_SEAT_TAG = "grwm_seat";
    private static final Map<UUID, EditSession> SESSIONS = new ConcurrentHashMap<>();

    public enum Part {
        HEAD("head", "Голова"),
        BODY("body", "Тело"),
        LEFT_ARM("left_arm", "Левая рука"),
        RIGHT_ARM("right_arm", "Правая рука"),
        LEFT_LEG("left_leg", "Левая нога"),
        RIGHT_LEG("right_leg", "Правая нога");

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

    private ArmorStandDialogEditor() {
    }

    public static void open(ServerPlayer player, ArmorStand stand, Part part) {
        if (!isValidTarget(player, stand)) {
            SESSIONS.remove(player.getUUID());
            return;
        }

        SESSIONS.put(player.getUUID(), new EditSession(stand.getUUID(), (ServerLevel) stand.level(), part));

        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        Rotations rot = getPose(stand, part);
        float curX = clampAngle(rot.x());
        float curY = clampAngle(rot.y());
        float curZ = clampAngle(rot.z());
        float curYaw = clampAngle(stand.getYRot());
        float curScale = (float) clampScale(getCurrentScale(stand), cfg);

        Component title = TextFormatter.format(cfg.guiTitle + " &8• &f" + part.label);

        List<Input> inputs = List.of(
                slider("x", "Ось X", -180.0f, 180.0f, curX, 1.0f),
                slider("y", "Ось Y", -180.0f, 180.0f, curY, 1.0f),
                slider("z", "Ось Z", -180.0f, 180.0f, curZ, 1.0f),
                slider("yaw", "Поворот стенда", -180.0f, 180.0f, curYaw, 1.0f),
                slider("scale", "Размер", (float) cfg.minScale, (float) cfg.maxScale, curScale, (float) cfg.scaleStep),
                new Input("arms", new BooleanInput(Component.literal("Руки"), stand.showArms(), "true", "false")),
                new Input("baseplate", new BooleanInput(Component.literal("Плита основания"), stand.showBasePlate(), "true", "false"))
        );

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(new ActionButton(
                new CommonButtonData(TextFormatter.format("&a✔ Применить"), 140),
                Optional.of(new CustomAll(ACTION_APPLY, Optional.empty()))
        ));
        buttons.add(new ActionButton(
                new CommonButtonData(TextFormatter.format("&e↺ Сбросить всё"), 140),
                Optional.of(new CustomAll(ACTION_RESET, Optional.empty()))
        ));

        for (Part p : Part.values()) {
            CompoundTag extra = new CompoundTag();
            extra.putString("targetPart", p.id);
            String label = (p == part ? "&b▶ " : "&7") + p.label;
            buttons.add(new ActionButton(
                    new CommonButtonData(TextFormatter.format(label), 140),
                    Optional.of(new CustomAll(ACTION_PART, Optional.of(extra)))
            ));
        }

        ActionButton exitButton = new ActionButton(
                new CommonButtonData(TextFormatter.format("&cЗакрыть"), 140),
                Optional.of(new CustomAll(ACTION_CLOSE, Optional.empty()))
        );

        CommonDialogData common = new CommonDialogData(
                title,
                Optional.empty(),
                true,
                false,
                DialogAction.WAIT_FOR_RESPONSE,
                List.of(),
                inputs
        );

        Dialog dialog = new MultiActionDialog(common, buttons, Optional.of(exitButton), 2);
        player.openDialog(Holder.direct(dialog));
    }

    public static boolean handleCustomClick(ServerPlayer player, Identifier id, Optional<Tag> payload) {
        if (!id.getNamespace().equals("grwm")) {
            return false;
        }
        if (!id.equals(ACTION_APPLY) && !id.equals(ACTION_PART) && !id.equals(ACTION_RESET) && !id.equals(ACTION_CLOSE)) {
            return false;
        }

        if (id.equals(ACTION_CLOSE)) {
            SESSIONS.remove(player.getUUID());
            player.closeContainer();
            return true;
        }

        EditSession session = SESSIONS.get(player.getUUID());
        if (session == null) {
            return true;
        }

        Entity entity = session.level().getEntity(session.standId());
        if (!(entity instanceof ArmorStand stand) || !isValidTarget(player, stand)) {
            SESSIONS.remove(player.getUUID());
            return true;
        }

        CompoundTag tag = payload.filter(t -> t instanceof CompoundTag)
                .map(t -> (CompoundTag) t)
                .orElseGet(CompoundTag::new);

        if (id.equals(ACTION_RESET)) {
            stand.setHeadPose(ArmorStand.DEFAULT_HEAD_POSE);
            stand.setBodyPose(ArmorStand.DEFAULT_BODY_POSE);
            stand.setLeftArmPose(ArmorStand.DEFAULT_LEFT_ARM_POSE);
            stand.setRightArmPose(ArmorStand.DEFAULT_RIGHT_ARM_POSE);
            stand.setLeftLegPose(ArmorStand.DEFAULT_LEFT_LEG_POSE);
            stand.setRightLegPose(ArmorStand.DEFAULT_RIGHT_LEG_POSE);
            setScale(stand, 1.0);
            playClick(player);
            open(player, stand, session.part());
            return true;
        }

        // Apply current slider & checkbox values safely
        applyPayload(stand, session.part(), tag);
        playClick(player);

        if (id.equals(ACTION_PART)) {
            String targetPartId = tag.getStringOr("targetPart", session.part().id);
            open(player, stand, Part.byId(targetPartId));
        } else {
            open(player, stand, session.part());
        }
        return true;
    }

    public static void clearSession(UUID playerId) {
        SESSIONS.remove(playerId);
    }

    public static void clearAll() {
        SESSIONS.clear();
    }

    private static void applyPayload(ArmorStand stand, Part part, CompoundTag tag) {
        GrwmConfig.ArmorStandConfig cfg = GrwmMod.getConfig().armorStand;
        Rotations cur = getPose(stand, part);

        float x = readFloat(tag, "x", cur.x());
        float y = readFloat(tag, "y", cur.y());
        float z = readFloat(tag, "z", cur.z());
        setPose(stand, part, new Rotations(clampAngle(x), clampAngle(y), clampAngle(z)));

        float yaw = clampAngle(readFloat(tag, "yaw", stand.getYRot()));
        stand.setYRot(yaw);
        stand.setYHeadRot(yaw);
        stand.setYBodyRot(yaw);

        double scale = clampScale(readFloat(tag, "scale", (float) getCurrentScale(stand)), cfg);
        setScale(stand, scale);

        boolean arms = readBool(tag, "arms", stand.showArms());
        stand.setShowArms(arms);

        boolean baseplate = readBool(tag, "baseplate", stand.showBasePlate());
        stand.setNoBasePlate(!baseplate);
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

    private static Input slider(String key, String label, float min, float max, float initial, float step) {
        float clampedInit = Math.max(min, Math.min(max, initial));
        NumberRangeInput.RangeInfo range = new NumberRangeInput.RangeInfo(
                min,
                max,
                Optional.of(clampedInit),
                Optional.of(step)
        );
        return new Input(key, new NumberRangeInput(260, Component.literal(label), "options.generic_value", range));
    }

    private static float readFloat(CompoundTag tag, String key, float fallback) {
        Tag raw = tag.get(key);
        if (raw == null) return fallback;
        float val = tag.getFloatOr(key, Float.NaN);
        if (Float.isFinite(val)) return val;
        // Fallback if client serialized as string
        String str = tag.getStringOr(key, "");
        if (!str.isEmpty()) {
            try {
                float parsed = Float.parseFloat(str);
                if (Float.isFinite(parsed)) return parsed;
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static boolean readBool(CompoundTag tag, String key, boolean fallback) {
        Tag raw = tag.get(key);
        if (raw == null) return fallback;
        String str = tag.getStringOr(key, "");
        if ("true".equalsIgnoreCase(str)) return true;
        if ("false".equalsIgnoreCase(str)) return false;
        return tag.getBooleanOr(key, fallback);
    }

    private static float clampAngle(float value) {
        if (!Float.isFinite(value)) return 0.0f;
        float wrapped = value % 360.0f;
        if (wrapped > 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return Math.max(-180.0f, Math.min(180.0f, wrapped));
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

    private static void playClick(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.MASTER, 0.4f, 1.2f);
    }
}
