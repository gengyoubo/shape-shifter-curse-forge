package net.onixary.shapeShifterCurseForge.integration.jei;

import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Example stacks for the recipe page; the recipe's own ingredients are never changed. */
final class AltarIngredientExamples {
    private AltarIngredientExamples() { }

    static List<ItemStack> forSlot(Ingredient ingredient, int index) {
        List<ItemStack> matches = List.of(ingredient.getItems());
        if (matches.size() > 1) {
            // Each slot starts at a different item, showing that one tag's items can be mixed.
            List<ItemStack> examples = new ArrayList<>(matches);
            Collections.rotate(examples, -index);
            return examples;
        }
        if (matches.isEmpty() || !matches.get(0).is(Items.ENCHANTED_BOOK)) return matches;

        // A book ingredient without a level would be shown as level 0, so list every real level.
        var stored = EnchantedBookItem.getEnchantments(matches.get(0));
        if (stored.size() != 1 || stored.getCompound(0).contains("lvl")) return matches;
        var enchantment = ForgeRegistries.ENCHANTMENTS.getValue(EnchantmentHelper.getEnchantmentId(stored.getCompound(0)));
        if (enchantment == null) return matches;
        List<ItemStack> books = new ArrayList<>();
        for (int level = enchantment.getMinLevel(); level <= enchantment.getMaxLevel(); level++) {
            ItemStack book = matches.get(0).copy();
            EnchantmentHelper.setEnchantmentLevel(EnchantedBookItem.getEnchantments(book).getCompound(0), level);
            if (ingredient.test(book)) books.add(book);
        }
        return books.isEmpty() ? matches : books;
    }
}
