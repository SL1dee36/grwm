package com.grwm.craft;

import com.grwm.GrwmMod;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Matches custom recipes across all supported stations:
 * - crafting_3x3 (shaped & shapeless)
 * - workbench (any size up to 5x5, shaped & shapeless)
 * - furnace, blast_furnace, smoker
 * - stonecutter
 * - anvil
 */
public final class CustomRecipeMatcher {
    private CustomRecipeMatcher() {
    }

    public static CraftModels.CustomRecipeDef matchGrid(
            String station,
            String workbenchId,
            int gridW,
            int gridH,
            List<ItemStack> grid
    ) {
        if (!GrwmMod.getConfig().crafts.enabled) {
            return null;
        }

        for (CraftModels.CustomRecipeDef recipe : CraftStorage.getRecipes()) {
            if (!station.equals(recipe.station)) {
                continue;
            }
            if ("workbench".equals(station) && !workbenchId.equals(recipe.workbenchId)) {
                continue;
            }
            if (recipe.result == null || recipe.result.isEmpty()) {
                continue;
            }
            if (recipe.shapeless) {
                if (matchesShapeless(grid, recipe.ingredients)) {
                    return recipe;
                }
            } else {
                if (matchesShaped(grid, gridW, gridH, recipe)) {
                    return recipe;
                }
            }
        }
        return null;
    }

    public static CraftModels.CustomRecipeDef matchFurnace(String station, ItemStack input) {
        if (!GrwmMod.getConfig().crafts.enabled || input.isEmpty()) {
            return null;
        }
        for (CraftModels.CustomRecipeDef recipe : CraftStorage.getRecipes()) {
            if (!station.equals(recipe.station)) continue;
            if (recipe.ingredients == null || recipe.ingredients.isEmpty()) continue;
            if (CustomItemFactory.matchesIngredient(input, recipe.ingredients.get(0))) {
                return recipe;
            }
        }
        return null;
    }

    public static List<CraftModels.CustomRecipeDef> matchStonecutter(ItemStack input) {
        List<CraftModels.CustomRecipeDef> matches = new ArrayList<>();
        if (!GrwmMod.getConfig().crafts.enabled || input.isEmpty()) {
            return matches;
        }
        for (CraftModels.CustomRecipeDef recipe : CraftStorage.getRecipes()) {
            if (!"stonecutter".equals(recipe.station)) continue;
            if (recipe.ingredients == null || recipe.ingredients.isEmpty()) continue;
            if (CustomItemFactory.matchesIngredient(input, recipe.ingredients.get(0))) {
                matches.add(recipe);
            }
        }
        return matches;
    }

    public static CraftModels.CustomRecipeDef matchAnvil(ItemStack left, ItemStack right) {
        if (!GrwmMod.getConfig().crafts.enabled || left.isEmpty() || right.isEmpty()) {
            return null;
        }
        for (CraftModels.CustomRecipeDef recipe : CraftStorage.getRecipes()) {
            if (!"anvil".equals(recipe.station)) continue;
            if (recipe.ingredients == null || recipe.ingredients.size() < 2) continue;
            if (CustomItemFactory.matchesIngredient(left, recipe.ingredients.get(0))
                    && CustomItemFactory.matchesIngredient(right, recipe.ingredients.get(1))) {
                return recipe;
            }
        }
        return null;
    }

    private static boolean matchesShapeless(List<ItemStack> grid, List<CraftModels.ItemRef> ingredients) {
        if (ingredients == null) return false;
        List<CraftModels.ItemRef> required = new ArrayList<>();
        for (CraftModels.ItemRef ref : ingredients) {
            if (ref != null && !ref.isEmpty()) {
                required.add(ref);
            }
        }
        if (required.isEmpty()) return false;

        List<ItemStack> nonEmpty = new ArrayList<>();
        for (ItemStack s : grid) {
            if (!s.isEmpty()) {
                nonEmpty.add(s);
            }
        }
        if (nonEmpty.size() != required.size()) {
            return false;
        }

        boolean[] used = new boolean[nonEmpty.size()];
        return matchShapelessRecursive(required, 0, nonEmpty, used);
    }

    private static boolean matchShapelessRecursive(
            List<CraftModels.ItemRef> required,
            int reqIdx,
            List<ItemStack> stacks,
            boolean[] used
    ) {
        if (reqIdx == required.size()) {
            return true;
        }
        CraftModels.ItemRef req = required.get(reqIdx);
        for (int i = 0; i < stacks.size(); i++) {
            if (!used[i] && CustomItemFactory.matchesIngredient(stacks.get(i), req)) {
                used[i] = true;
                if (matchShapelessRecursive(required, reqIdx + 1, stacks, used)) {
                    return true;
                }
                used[i] = false;
            }
        }
        return false;
    }

    private static boolean matchesShaped(List<ItemStack> grid, int gridW, int gridH, CraftModels.CustomRecipeDef recipe) {
        int rW = Math.max(1, recipe.gridWidth);
        int rH = Math.max(1, recipe.gridHeight);
        List<CraftModels.ItemRef> rIng = recipe.ingredients;
        if (rIng == null || rIng.isEmpty()) return false;

        // Compute tight bounding box of the recipe
        int rMinX = rW, rMaxX = -1, rMinY = rH, rMaxY = -1;
        for (int y = 0; y < rH; y++) {
            for (int x = 0; x < rW; x++) {
                int idx = y * rW + x;
                CraftModels.ItemRef ref = idx < rIng.size() ? rIng.get(idx) : null;
                if (ref != null && !ref.isEmpty()) {
                    if (x < rMinX) rMinX = x;
                    if (x > rMaxX) rMaxX = x;
                    if (y < rMinY) rMinY = y;
                    if (y > rMaxY) rMaxY = y;
                }
            }
        }
        if (rMaxX < rMinX) return false;

        // Compute tight bounding box of the player's grid
        int gMinX = gridW, gMaxX = -1, gMinY = gridH, gMaxY = -1;
        for (int y = 0; y < gridH; y++) {
            for (int x = 0; x < gridW; x++) {
                ItemStack s = grid.get(y * gridW + x);
                if (!s.isEmpty()) {
                    if (x < gMinX) gMinX = x;
                    if (x > gMaxX) gMaxX = x;
                    if (y < gMinY) gMinY = y;
                    if (y > gMaxY) gMaxY = y;
                }
            }
        }
        if (gMaxX < gMinX) return false;

        int boxW = rMaxX - rMinX + 1;
        int boxH = rMaxY - rMinY + 1;
        if (boxW != (gMaxX - gMinX + 1) || boxH != (gMaxY - gMinY + 1)) {
            return false;
        }

        // Compare cell-by-cell within the bounding box
        for (int dy = 0; dy < boxH; dy++) {
            for (int dx = 0; dx < boxW; dx++) {
                int rIdx = (rMinY + dy) * rW + (rMinX + dx);
                CraftModels.ItemRef ref = rIdx < rIng.size() ? rIng.get(rIdx) : null;
                ItemStack stack = grid.get((gMinY + dy) * gridW + (gMinX + dx));
                if (!CustomItemFactory.matchesIngredient(stack, ref)) {
                    return false;
                }
            }
        }
        return true;
    }
}
