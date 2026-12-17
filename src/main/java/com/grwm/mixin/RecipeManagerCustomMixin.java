package com.grwm.mixin;

import com.grwm.GrwmMod;
import com.grwm.craft.CraftModels;
import com.grwm.craft.CraftStorage;
import com.grwm.craft.CustomItemFactory;
import com.grwm.craft.CustomRecipeMatcher;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.BlastingRecipe;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SelectableRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmokingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Mixin(RecipeManager.class)
public abstract class RecipeManagerCustomMixin {
    @Shadow
    @Final
    private RecipeMap recipes;

    @Unique
    private HolderLookup.Provider grwm$registries;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void grwm$captureRegistries(HolderLookup.Provider registries, CallbackInfo ci) {
        this.grwm$registries = registries;
    }

    @SuppressWarnings("unchecked")
    @Inject(
            method = "getRecipeFor(Lnet/minecraft/world/item/crafting/RecipeType;Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/world/level/Level;)Ljava/util/Optional;",
            at = @At("HEAD"),
            cancellable = true
    )
    private <I extends RecipeInput, T extends Recipe<I>> void grwm$matchCustomCooking(
            RecipeType<T> recipeType,
            I input,
            Level level,
            CallbackInfoReturnable<Optional<RecipeHolder<T>>> cir
    ) {
        if (!(input instanceof SingleRecipeInput singleInput)) {
            return;
        }
        String station = grwm$stationForType(recipeType);
        if (station == null) {
            return;
        }

        CraftModels.CustomRecipeDef match = CustomRecipeMatcher.matchFurnace(station, singleInput.item());
        if (match == null) {
            return;
        }

        ItemStack result = CustomItemFactory.buildFromRef(match.result, level.registryAccess());
        if (result.isEmpty()) {
            return;
        }

        Recipe.CommonInfo commonInfo = new Recipe.CommonInfo(true);
        AbstractCookingRecipe.CookingBookInfo bookInfo = new AbstractCookingRecipe.CookingBookInfo(CookingBookCategory.MISC, "");
        Ingredient ing = Ingredient.of(singleInput.item().getItem());
        ItemStackTemplate template = ItemStackTemplate.fromNonEmptyStack(result);
        int cookTime = Math.max(1, match.cookingTime);

        AbstractCookingRecipe recipe = switch (station) {
            case "blast_furnace" -> new BlastingRecipe(commonInfo, bookInfo, ing, template, match.experience, cookTime);
            case "smoker" -> new SmokingRecipe(commonInfo, bookInfo, ing, template, match.experience, cookTime);
            default -> new SmeltingRecipe(commonInfo, bookInfo, ing, template, match.experience, cookTime);
        };

        ResourceKey<Recipe<?>> key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("grwm", "cook_" + match.id));
        cir.setReturnValue(Optional.of(new RecipeHolder<>(key, (T) recipe)));
    }

    @Inject(method = "stonecutterRecipes", at = @At("RETURN"), cancellable = true)
    private void grwm$appendCustomStonecutter(CallbackInfoReturnable<SelectableRecipe.SingleInputSet<StonecutterRecipe>> cir) {
        grwm$injectStonecutterEntries(cir);
    }

    @Inject(method = "getSynchronizedStonecutterRecipes", at = @At("RETURN"), cancellable = true)
    private void grwm$appendSyncedStonecutter(CallbackInfoReturnable<SelectableRecipe.SingleInputSet<StonecutterRecipe>> cir) {
        grwm$injectStonecutterEntries(cir);
    }

    @Unique
    private void grwm$injectStonecutterEntries(CallbackInfoReturnable<SelectableRecipe.SingleInputSet<StonecutterRecipe>> cir) {
        if (!GrwmMod.getConfig().crafts.enabled) {
            return;
        }
        List<CraftModels.CustomRecipeDef> customList = new ArrayList<>();
        for (CraftModels.CustomRecipeDef def : CraftStorage.getRecipes()) {
            if ("stonecutter".equals(def.station) && def.ingredients != null && !def.ingredients.isEmpty()
                    && def.result != null && !def.result.isEmpty()) {
                customList.add(def);
            }
        }
        if (customList.isEmpty()) {
            return;
        }

        SelectableRecipe.SingleInputSet<StonecutterRecipe> original = cir.getReturnValue();
        List<SelectableRecipe.SingleInputEntry<StonecutterRecipe>> merged = new ArrayList<>(original.entries());

        for (CraftModels.CustomRecipeDef def : customList) {
            ItemStack inStack = CustomItemFactory.buildFromRef(def.ingredients.get(0), this.grwm$registries);
            ItemStack outStack = CustomItemFactory.buildFromRef(def.result, this.grwm$registries);
            if (inStack.isEmpty() || outStack.isEmpty()) continue;

            Ingredient ing = Ingredient.of(inStack.getItem());
            ItemStackTemplate outTemplate = ItemStackTemplate.fromNonEmptyStack(outStack);
            StonecutterRecipe recipe = new StonecutterRecipe(new Recipe.CommonInfo(true), ing, outTemplate);
            ResourceKey<Recipe<?>> key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("grwm", "sc_" + def.id));
            RecipeHolder<StonecutterRecipe> holder = new RecipeHolder<>(key, recipe);
            SelectableRecipe<StonecutterRecipe> selectable = new SelectableRecipe<>(
                    new SlotDisplay.ItemStackSlotDisplay(outTemplate),
                    Optional.of(holder)
            );
            merged.add(new SelectableRecipe.SingleInputEntry<>(ing, selectable));
        }

        cir.setReturnValue(new SelectableRecipe.SingleInputSet<>(merged));
    }

    @Unique
    private static String grwm$stationForType(RecipeType<?> type) {
        if (type == RecipeType.SMELTING) return "furnace";
        if (type == RecipeType.BLASTING) return "blast_furnace";
        if (type == RecipeType.SMOKING) return "smoker";
        return null;
    }
}
