package com.grwm.craft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CraftModels {
    private CraftModels() {
    }

    public static class AttributeDef {
        public String attribute = "minecraft:attack_damage";
        public double amount = 1.0;
        public String operation = "ADD_VALUE"; // ADD_VALUE, ADD_MULTIPLIED_BASE, ADD_MULTIPLIED_TOTAL
        public String slot = "MAINHAND";       // MAINHAND, OFFHAND, HEAD, CHEST, LEGS, FEET, ARMOR, ANY
    }

    public static class CustomItemDef {
        public String id = "";
        public String material = "minecraft:diamond";
        public String name = "";
        public List<String> lore = new ArrayList<>();
        public Map<String, Integer> enchantments = new LinkedHashMap<>();
        public List<AttributeDef> attributes = new ArrayList<>();
        public boolean unbreakable = false;
        public Boolean glint = null;
        public Integer customModelData = null;
        public Integer maxStackSize = null;
    }

    public static class WorkbenchDef {
        public String id = "";
        public String name = "&bКастомный верстак";
        public List<String> lore = new ArrayList<>();
        public String block = "minecraft:crafting_table";
        public int width = 5;
        public int height = 5;
        public boolean glint = true;
    }

    public static class ItemRef {
        public String type = "vanilla"; // vanilla, custom, workbench
        public String id = "";
        public int count = 1;

        public ItemRef() {
        }

        public ItemRef(String type, String id, int count) {
            this.type = type;
            this.id = id;
            this.count = count;
        }

        public boolean isEmpty() {
            return id == null || id.isBlank() || count <= 0;
        }
    }

    public static class CustomRecipeDef {
        public String id = "";
        /**
         * Supported stations:
         * - crafting_3x3
         * - workbench (uses workbenchId)
         * - furnace
         * - blast_furnace
         * - smoker
         * - stonecutter
         * - anvil
         */
        public String station = "crafting_3x3";
        public String workbenchId = "";
        public boolean shapeless = false;
        public int gridWidth = 3;
        public int gridHeight = 3;
        public List<ItemRef> ingredients = new ArrayList<>();
        public ItemRef result = new ItemRef("vanilla", "minecraft:diamond", 1);
        public int cookingTime = 200;
        public float experience = 0.5f;
        public int anvilCost = 5;
    }
}
