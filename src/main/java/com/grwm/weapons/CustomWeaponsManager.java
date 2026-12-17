package com.grwm.weapons;

import com.grwm.util.TextFormatter;
import com.grwm.util.TooltipBadges;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom unique swords with embedded resource pack textures, lore, stats, and active/passive abilities:
 * 1. Crimson Reaper (grwm:crimson_blade) — Bleed on hit + Blood Wave lifesteal on right-click
 * 2. Abyss Blade (grwm:abyss_blade) — 4th-hit Sonic Echo + Shadow Dash on right-click
 */
public final class CustomWeaponsManager {
    public static final String TAG_WEAPON = "grwm_weapon_id";
    public static final String ID_CRIMSON = "crimson_blade";
    public static final String ID_ABYSS = "abyss_blade";

    public static final Identifier MODEL_CRIMSON = Identifier.fromNamespaceAndPath("grwm", "crimson_blade");
    public static final Identifier MODEL_ABYSS = Identifier.fromNamespaceAndPath("grwm", "abyss_blade");

    private static final BlockParticleOption BLOOD_PARTICLE =
            new BlockParticleOption(ParticleTypes.BLOCK, Blocks.REDSTONE_BLOCK.defaultBlockState());

    private static final class BleedState {
        final ServerLevel level;
        final LivingEntity target;
        final UUID attackerId;
        int ticksRemaining;

        BleedState(ServerLevel level, LivingEntity target, UUID attackerId, int ticksRemaining) {
            this.level = level;
            this.target = target;
            this.attackerId = attackerId;
            this.ticksRemaining = ticksRemaining;
        }
    }

    private static final Map<UUID, BleedState> BLEEDING = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> ABYSS_COMBO = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> CRIMSON_COOLDOWN = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> ABYSS_COOLDOWN = new ConcurrentHashMap<>();

    private CustomWeaponsManager() {
    }

    public static ItemStack createCrimsonBlade() {
        ItemStack stack = new ItemStack(Items.NETHERITE_SWORD);
        stack.set(DataComponents.ITEM_MODEL, MODEL_CRIMSON);
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&cКровавый жнец"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Выкован из багровой стали и слёз гаста."),
                TextFormatter.formatNoItalic("&cКровотечение: &735% шанс (100% при крите) на 4 сек."),
                TextFormatter.formatNoItalic("&cЖажда крови (ПКМ): &7кровавая волна 6 бл. + лечение (кд 14с).")
        )));

        ItemAttributeModifiers mods = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(Identifier.fromNamespaceAndPath("grwm", "crimson_dmg"), 8.5, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(Identifier.fromNamespaceAndPath("grwm", "crimson_spd"), -2.5, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .build();
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS, mods);

        tagWeapon(stack, ID_CRIMSON);
        TooltipBadges.apply(stack, TooltipBadges.Category.WEAPON);
        return stack;
    }

    public static ItemStack createAbyssBlade() {
        ItemStack stack = new ItemStack(Items.NETHERITE_SWORD);
        stack.set(DataComponents.ITEM_MODEL, MODEL_ABYSS);
        stack.set(DataComponents.CUSTOM_NAME, TextFormatter.formatNoItalic("&3Клинок бездны"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                TextFormatter.formatNoItalic("&7Пропитан шёпотом древних глубин и скалка."),
                TextFormatter.formatNoItalic("&3Эхо глубин: &7каждый 4-й удар выпускает звуковой импульс (+4 урона)."),
                TextFormatter.formatNoItalic("&3Теневой рывок (ПКМ): &7рывок 7 бл. сквозь врагов + Тьма (кд 10с).")
        )));

        ItemAttributeModifiers mods = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(Identifier.fromNamespaceAndPath("grwm", "abyss_dmg"), 8.0, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(Identifier.fromNamespaceAndPath("grwm", "abyss_spd"), -2.35, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .build();
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS, mods);

        tagWeapon(stack, ID_ABYSS);
        TooltipBadges.apply(stack, TooltipBadges.Category.WEAPON);
        return stack;
    }

    public static String getWeaponId(ItemStack stack) {
        if (stack.isEmpty()) return "";
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null ? data.copyTag().getStringOr(TAG_WEAPON, "") : "";
    }

    private static void tagWeapon(ItemStack stack, String id) {
        CompoundTag tag = new CompoundTag();
        tag.putString(TAG_WEAPON, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /**
     * 3x3 recipe for Crimson Blade:
     * R G R
     * B S B
     * R N R
     */
    public static boolean matchesCrimsonRecipe(int width, int height, List<ItemStack> grid) {
        if (width != 3 || height != 3 || grid.size() < 9) return false;
        return grid.get(0).is(Items.REDSTONE_BLOCK)
                && grid.get(1).is(Items.GHAST_TEAR)
                && grid.get(2).is(Items.REDSTONE_BLOCK)
                && grid.get(3).is(Items.BLAZE_ROD)
                && grid.get(4).is(Items.NETHERITE_SWORD)
                && grid.get(5).is(Items.BLAZE_ROD)
                && grid.get(6).is(Items.REDSTONE_BLOCK)
                && grid.get(7).is(Items.NETHERITE_INGOT)
                && grid.get(8).is(Items.REDSTONE_BLOCK);
    }

    /**
     * 3x3 recipe for Abyss Blade:
     * E C E
     * D S D
     * E N E
     */
    public static boolean matchesAbyssRecipe(int width, int height, List<ItemStack> grid) {
        if (width != 3 || height != 3 || grid.size() < 9) return false;
        return grid.get(0).is(Items.ECHO_SHARD)
                && grid.get(1).is(Items.SCULK_CATALYST)
                && grid.get(2).is(Items.ECHO_SHARD)
                && isDeepslate(grid.get(3))
                && grid.get(4).is(Items.NETHERITE_SWORD)
                && isDeepslate(grid.get(5))
                && grid.get(6).is(Items.ECHO_SHARD)
                && grid.get(7).is(Items.NETHERITE_INGOT)
                && grid.get(8).is(Items.ECHO_SHARD);
    }

    private static boolean isDeepslate(ItemStack s) {
        return s.is(Items.DEEPSLATE_BRICKS) || s.is(Items.COBBLED_DEEPSLATE) || s.is(Items.DEEPSLATE);
    }

    public static void register() {
        // Passive hit effects
        ServerLivingEntityEvents.AFTER_DAMAGE.register((target, source, baseDamage, damageTaken, blocked) -> {
            if (damageTaken <= 0 || !(source.getEntity() instanceof ServerPlayer attacker)) return;
            if (!(target.level() instanceof ServerLevel level)) return;

            String id = getWeaponId(attacker.getMainHandItem());
            if (id.isEmpty()) return;

            if (ID_CRIMSON.equals(id)) {
                boolean crit = attacker.fallDistance > 0.0f && !attacker.onGround();
                if (crit || ThreadLocalRandom.current().nextDouble() < 0.35) {
                    BLEEDING.put(target.getUUID(), new BleedState(level, target, attacker.getUUID(), 80));
                    level.sendParticles(BLOOD_PARTICLE, target.getX(), target.getY() + target.getBbHeight() * 0.5, target.getZ(),
                            10, 0.3, 0.4, 0.3, 0.05);
                }
            } else if (ID_ABYSS.equals(id)) {
                int hits = ABYSS_COMBO.merge(attacker.getUUID(), 1, Integer::sum);
                if (hits >= 4) {
                    ABYSS_COMBO.put(attacker.getUUID(), 0);
                    target.hurtServer(level, level.damageSources().sonicBoom(attacker), 4.0f);
                    Vec3 kb = target.position().subtract(attacker.position()).normalize();
                    target.setDeltaMovement(target.getDeltaMovement().add(kb.x * 0.65, 0.25, kb.z * 0.65));
                    target.needsSync = true;
                    level.sendParticles(ParticleTypes.SONIC_BOOM, target.getX(), target.getY() + 1.0, target.getZ(), 1, 0, 0, 0, 0);
                    level.sendParticles(ParticleTypes.SCULK_SOUL, target.getX(), target.getY() + 1.0, target.getZ(), 12, 0.4, 0.4, 0.4, 0.05);
                    level.playSound(null, target.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.45f, 1.3f);
                }
            }
        });

        // Active right-click abilities
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            ItemStack stack = sp.getMainHandItem();
            String id = getWeaponId(stack);
            if (id.isEmpty()) return InteractionResult.PASS;

            ServerLevel level = sp.level();
            long now = level.getServer().getTickCount();

            if (ID_CRIMSON.equals(id)) {
                long readyAt = CRIMSON_COOLDOWN.getOrDefault(sp.getUUID(), 0L);
                if (now < readyAt) {
                    int sec = (int) Math.ceil((readyAt - now) / 20.0);
                    sp.sendOverlayMessage(TextFormatter.formatNoItalic("&cЖажда крови перезаряжается: " + sec + " сек."));
                    return InteractionResult.PASS;
                }
                CRIMSON_COOLDOWN.put(sp.getUUID(), now + 280L); // 14 seconds
                castBloodWave(sp, level);
                return InteractionResult.SUCCESS;
            }

            if (ID_ABYSS.equals(id)) {
                long readyAt = ABYSS_COOLDOWN.getOrDefault(sp.getUUID(), 0L);
                if (now < readyAt) {
                    int sec = (int) Math.ceil((readyAt - now) / 20.0);
                    sp.sendOverlayMessage(TextFormatter.formatNoItalic("&3Теневой рывок перезаряжается: " + sec + " сек."));
                    return InteractionResult.PASS;
                }
                ABYSS_COOLDOWN.put(sp.getUUID(), now + 200L); // 10 seconds
                castShadowDash(sp, level);
                return InteractionResult.SUCCESS;
            }

            return InteractionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(CustomWeaponsManager::onTick);
    }

    private static void castBloodWave(ServerPlayer player, ServerLevel level) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();

        level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.2f, 0.7f);

        int hitCount = 0;
        for (int step = 1; step <= 6; step++) {
            Vec3 p = eye.add(look.scale(step));
            level.sendParticles(BLOOD_PARTICLE, p.x, p.y - 0.3, p.z, 8, 0.5, 0.25, 0.5, 0.04);
            if (step % 2 == 0) {
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, p.x, p.y - 0.2, p.z, 1, 0.2, 0.1, 0.2, 0.0);
            }
            AABB box = new AABB(p.x - 1.3, p.y - 1.3, p.z - 1.3, p.x + 1.3, p.y + 1.3, p.z + 1.3);
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, en -> en != player && en.isAlive())) {
                if (e.hurtServer(level, level.damageSources().playerAttack(player), 5.0f)) {
                    BLEEDING.put(e.getUUID(), new BleedState(level, e, player.getUUID(), 80));
                    hitCount++;
                }
            }
        }
        if (hitCount > 0) {
            player.heal(Math.min(8.0f, hitCount * 1.5f));
            level.sendParticles(ParticleTypes.HEART, player.getX(), player.getY() + 1.6, player.getZ(), 4, 0.3, 0.2, 0.3, 0.02);
        }
    }

    private static void castShadowDash(ServerPlayer player, ServerLevel level) {
        Vec3 start = player.position();
        Vec3 look = player.getLookAngle().normalize();

        player.setDeltaMovement(look.x * 1.55, Math.max(0.22, look.y * 0.75 + 0.18), look.z * 1.55);
        player.needsSync = true;

        level.playSound(null, player.blockPosition(), SoundEvents.WARDEN_TENDRIL_CLICKS, SoundSource.PLAYERS, 1.1f, 1.2f);
        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 0.8f);

        for (int step = 1; step <= 7; step++) {
            Vec3 p = start.add(look.scale(step)).add(0, 1.0, 0);
            level.sendParticles(ParticleTypes.SCULK_SOUL, p.x, p.y, p.z, 4, 0.3, 0.3, 0.3, 0.03);
            AABB box = new AABB(p.x - 1.2, p.y - 1.2, p.z - 1.2, p.x + 1.2, p.y + 1.2, p.z + 1.2);
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, en -> en != player && en.isAlive())) {
                e.hurtServer(level, level.damageSources().playerAttack(player), 4.0f);
                e.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 60, 0));
            }
        }
    }

    private static void onTick(MinecraftServer server) {
        if (BLEEDING.isEmpty()) return;
        Iterator<Map.Entry<UUID, BleedState>> it = BLEEDING.entrySet().iterator();
        while (it.hasNext()) {
            BleedState st = it.next().getValue();
            if (!st.target.isAlive() || st.target.isRemoved() || st.ticksRemaining <= 0) {
                it.remove();
                continue;
            }
            st.ticksRemaining--;
            if (st.ticksRemaining % 20 == 0) {
                st.target.hurtServer(st.level, st.level.damageSources().magic(), 1.5f);
                st.level.sendParticles(BLOOD_PARTICLE,
                        st.target.getX(), st.target.getY() + st.target.getBbHeight() * 0.5, st.target.getZ(),
                        8, 0.25, 0.35, 0.25, 0.04);
            }
        }
    }
}
