package net.onixary.shapeShifterCurseForge.integration.jei;

import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.onixary.shapeShifterCurseForge.recipe.altar.AltarRecipe;
import net.onixary.shapeShifterCurseForge.recipe.altar.AltarShapedRecipe;

import java.util.Comparator;
import java.util.List;

/** JEI presentation data for the altar custom recipe types. */
public record MachineJeiRecipe(ResourceLocation id, List<Ingredient> grid, Ingredient catalyst,
                               ItemStack output, int recipeTime, int fuelCost,
                               ResourceLocation requiredAdvancement) {
    public static List<MachineJeiRecipe> load(RecipeManager recipes, RegistryAccess registries) {
        return recipes.getRecipes().stream()
                .filter(AltarRecipe.class::isInstance)
                .map(AltarRecipe.class::cast)
                .sorted(Comparator.comparing(Recipe::getId))
                .map(recipe -> from(recipe, registries))
                .toList();
    }

    private static MachineJeiRecipe from(AltarRecipe recipe, RegistryAccess registries) {
        NonNullList<Ingredient> grid = NonNullList.withSize(9, Ingredient.EMPTY);
        if (recipe instanceof AltarShapedRecipe shaped) {
            for (int y = 0; y < shaped.getHeight(); y++) {
                for (int x = 0; x < shaped.getWidth(); x++) {
                    grid.set(x + y * 3, shaped.ingredientAt(x, y));
                }
            }
        } else {
            for (int i = 0; i < recipe.getIngredients().size(); i++) grid.set(i, recipe.getIngredients().get(i));
        }
        return new MachineJeiRecipe(recipe.getId(), List.copyOf(grid), recipe.getCatalyst(),
                recipe.getResultItem(registries), recipe.getRecipeTime(),
                recipe.totalFuelUsage(), recipe.getRequiredAdvancement());
    }
}
