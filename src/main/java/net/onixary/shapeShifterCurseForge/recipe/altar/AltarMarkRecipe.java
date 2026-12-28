package net.onixary.shapeShifterCurseForge.recipe.altar;

import com.google.gson.JsonObject;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.onixary.shapeShifterCurseForge.items.MorphScaleItems;
import net.onixary.shapeShifterCurseForge.registry.ModRecipeSerializers;

/** Fabric's built-in altar recipes: marks one item as morph-scale food or equipment, keeping its NBT. */
public record AltarMarkRecipe(ResourceLocation id, boolean food, Ingredient catalyst, int time,
                              int fuel) implements AltarRecipe {
    private String marker() {
        return food ? MorphScaleItems.FOOD_MARKER_KEY : MorphScaleItems.MARKER_KEY;
    }

    /** The only occupied grid slot, or -1. */
    private static int onlySlot(Container inv) {
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty()) continue;
            if (slot >= 0) return -1;
            slot = i;
        }
        return slot;
    }

    @Override
    public boolean matches(Container inv, Level level) {
        ItemStack core = inv.getItem(9);
        if (catalyst.isEmpty() ? !core.isEmpty() : !catalyst.test(core)) return false;
        int slot = onlySlot(inv);
        if (slot < 0) return false;
        ItemStack stack = inv.getItem(slot);
        if (food) return stack.isEdible() && (stack.getTag() == null || !stack.getTag().getBoolean(marker()));
        return !MorphScaleItems.hasUpgradeMarker(stack);
    }

    @Override
    public ItemStack assemble(Container inv, RegistryAccess access) {
        int slot = onlySlot(inv);
        return slot < 0 ? ItemStack.EMPTY : mark(inv.getItem(slot).copyWithCount(1));
    }

    private ItemStack mark(ItemStack stack) {
        stack.getOrCreateTag().putBoolean(marker(), true);
        return stack;
    }

    /** Example input for recipe viewers. */
    public ItemStack exampleInput() {
        return new ItemStack(food ? Items.APPLE : Items.DIAMOND_CHESTPLATE);
    }

    @Override public ItemStack getResultItem(RegistryAccess access) { return mark(exampleInput()); }
    @Override public NonNullList<Ingredient> getIngredients() { return NonNullList.of(Ingredient.EMPTY, Ingredient.of(exampleInput())); }
    @Override public boolean isSpecial() { return true; }
    @Override public int getRecipeTime() { return time; }
    @Override public int getFuelCost() { return fuel; }
    @Override public Ingredient getCatalyst() { return catalyst; }
    @Override public boolean canCraft(Player player) { return true; }
    @Override public boolean canCraftInDimensions(int width, int height) { return true; }
    @Override public ResourceLocation getId() { return id; }
    @Override public RecipeSerializer<?> getSerializer() { return ModRecipeSerializers.ALTAR_MARK.get(); }
    @Override public RecipeType<?> getType() { return ModRecipeSerializers.ALTAR_SHAPELESS_TYPE.get(); }

    public static final class Serializer implements RecipeSerializer<AltarMarkRecipe> {
        @Override
        public AltarMarkRecipe fromJson(ResourceLocation id, JsonObject json) {
            int time = GsonHelper.getAsInt(json, "time", 200);
            int fuel = GsonHelper.getAsInt(json, "fuel_cost", 1);
            AltarRecipe.totalFuelCost(json, time, fuel); // validates the ranges
            return new AltarMarkRecipe(id, GsonHelper.getAsBoolean(json, "food", false),
                    json.has("catalyst") ? Ingredient.fromJson(json.get("catalyst"), false) : Ingredient.EMPTY,
                    time, fuel);
        }

        @Override
        public AltarMarkRecipe fromNetwork(ResourceLocation id, FriendlyByteBuf buffer) {
            return new AltarMarkRecipe(id, buffer.readBoolean(), Ingredient.fromNetwork(buffer),
                    buffer.readVarInt(), buffer.readVarInt());
        }

        @Override
        public void toNetwork(FriendlyByteBuf buffer, AltarMarkRecipe recipe) {
            buffer.writeBoolean(recipe.food);
            recipe.catalyst.toNetwork(buffer);
            buffer.writeVarInt(recipe.time);
            buffer.writeVarInt(recipe.fuel);
        }
    }
}
